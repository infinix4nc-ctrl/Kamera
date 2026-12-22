package com.servis.monitor

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.*
import android.widget.*
import org.webrtc.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val egl by lazy { EglBase.create() }
    private lateinit var factory: PeerConnectionFactory
    private var pc: PeerConnection? = null
    private var server: ServerSocket? = null
    private var capturer: CameraVideoCapturer? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(applicationContext)
                .createInitializationOptions())
        factory = PeerConnectionFactory.builder()
            // supaya jaringan hotspot di HP pengirim ikut terbaca
            .setOptions(PeerConnectionFactory.Options().apply { disableNetworkMonitor = true })
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()

        AlertDialog.Builder(this).setTitle("Pakai HP ini sebagai?")
            .setCancelable(false)
            .setPositiveButton("Kirim kamera (Oppo)") { _, _ ->
                if (checkSelfPermission(Manifest.permission.CAMERA) == 0) kirim()
                else requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
            }
            .setNegativeButton("Lihat (tablet)") { _, _ -> tanyaAlamat() }
            .show()
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (r.firstOrNull() == 0) kirim() else pesan("Izin kamera ditolak")
    }

    private fun pesan(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }

    private fun buatPc(selesai: CountDownLatch, adaVideo: (VideoTrack) -> Unit): PeerConnection {
        val config = PeerConnection.RTCConfiguration(emptyList())
        config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        return factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {
                if (s == PeerConnection.IceGatheringState.COMPLETE) selesai.countDown()
            }
            override fun onTrack(t: RtpTransceiver) {
                (t.receiver.track() as? VideoTrack)?.let(adaVideo)
            }
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) { pesan("Status: $s") }
            override fun onSignalingChange(s: PeerConnection.SignalingState) {}
            override fun onIceConnectionReceivingChange(r: Boolean) {}
            override fun onIceCandidate(c: IceCandidate) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
            override fun onAddStream(s: MediaStream) {}
            override fun onRemoveStream(s: MediaStream) {}
            override fun onDataChannel(d: DataChannel) {}
            override fun onRenegotiationNeeded() {}
        })!!
    }

    // jalankan operasi SDP dan tunggu hasilnya
    private fun tunggu(aksi: (SdpObserver) -> Unit): SessionDescription? {
        val latch = CountDownLatch(1)
        var hasil: SessionDescription? = null
        aksi(object : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription) { hasil = d; latch.countDown() }
            override fun onSetSuccess() { latch.countDown() }
            override fun onCreateFailure(e: String) { pesan(e); latch.countDown() }
            override fun onSetFailure(e: String) { pesan(e); latch.countDown() }
        })
        latch.await(5, TimeUnit.SECONDS)
        return hasil
    }

    private fun kirim() {
        val cam = Camera2Enumerator(this)
        val nama = cam.deviceNames.first { cam.isBackFacing(it) }
        val source = factory.createVideoSource(false)
        capturer = cam.createCapturer(nama, null).apply {
            initialize(SurfaceTextureHelper.create("cam", egl.eglBaseContext),
                applicationContext, source.capturerObserver)
            startCapture(1280, 720, 30)
        }
        val track = factory.createVideoTrack("v", source)

        val ip = NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address && !it.isLoopbackAddress }
            .joinToString("\n") { it.hostAddress ?: "" }
        setContentView(TextView(this).apply {
            text = "Kamera siap. Ketik di tablet:\n$ip\n\nBiarkan app ini tetap terbuka."
            textSize = 22f
            gravity = Gravity.CENTER
        })

        thread {
            try {
                server = ServerSocket(8888)
                while (true) server!!.accept().use { s ->
                    val masuk = DataInputStream(s.getInputStream())
                    val offer = masuk.readUTF()
                    pc?.close()
                    val selesai = CountDownLatch(1)
                    val p = buatPc(selesai) {}
                    pc = p
                    tunggu { p.setRemoteDescription(it, SessionDescription(SessionDescription.Type.OFFER, offer)) }
                    p.addTrack(track, listOf("s"))
                    val answer = tunggu { p.createAnswer(it, MediaConstraints()) }!!
                    tunggu { p.setLocalDescription(it, answer) }
                    selesai.await(3, TimeUnit.SECONDS)
                    DataOutputStream(s.getOutputStream()).writeUTF(p.localDescription.description)
                }
            } catch (e: Exception) { if (!isDestroyed) pesan("Error: ${e.message}") }
        }
    }

    private fun tanyaAlamat() {
        val prefs = getSharedPreferences("set", MODE_PRIVATE)
        val input = EditText(this).apply { setText(prefs.getString("ip2", "192.168.43.1")) }
        AlertDialog.Builder(this).setTitle("Alamat yang tampil di Oppo").setView(input)
            .setCancelable(false)
            .setPositiveButton("Sambung") { _, _ ->
                val ip = input.text.toString().trim()
                prefs.edit().putString("ip2", ip).apply()
                lihat(ip)
            }.show()
    }

    private fun lihat(ip: String) {
        val layar = SurfaceViewRenderer(this).apply {
            init(egl.eglBaseContext, null)
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        }
        val induk = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            addView(layar, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        }
        setContentView(induk)

        // cubit untuk zoom, geser untuk pindah
        val zoom = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val z = (layar.scaleX * d.scaleFactor).coerceIn(1f, 6f)
                layar.scaleX = z; layar.scaleY = z
                return true
            }
        })
        val geser = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
                val x = layar.width * (layar.scaleX - 1) / 2
                val y = layar.height * (layar.scaleY - 1) / 2
                layar.translationX = (layar.translationX - dx).coerceIn(-x, x)
                layar.translationY = (layar.translationY - dy).coerceIn(-y, y)
                return true
            }
        })
        induk.setOnTouchListener { _, e -> zoom.onTouchEvent(e); geser.onTouchEvent(e); true }

        thread {
            try {
                val selesai = CountDownLatch(1)
                val p = buatPc(selesai) { it.addSink(layar) }
                pc = p
                p.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
                    RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
                val offer = tunggu { p.createOffer(it, MediaConstraints()) }!!
                tunggu { p.setLocalDescription(it, offer) }
                selesai.await(3, TimeUnit.SECONDS)
                Socket().use { s ->
                    s.connect(InetSocketAddress(ip, 8888), 5000)
                    DataOutputStream(s.getOutputStream()).writeUTF(p.localDescription.description)
                    val answer = DataInputStream(s.getInputStream()).readUTF()
                    tunggu { p.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) }
                }
            } catch (e: Exception) {
                pesan("Gagal sambung: ${e.message}")
                runOnUiThread { tanyaAlamat() }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        server?.close()
        capturer?.stopCapture()
        pc?.close()
    }
}
