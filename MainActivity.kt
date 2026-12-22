package com.servis.monitor

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val prefs by lazy { getSharedPreferences("set", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        web = WebView(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            settings.builtInZoomControls = true   // zoom cubit
            settings.displayZoomControls = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
        }
        val tombol = Button(this).apply {
            text = "Alamat"
            alpha = 0.5f
            setOnClickListener { tanyaAlamat() }
        }
        setContentView(FrameLayout(this).apply {
            addView(web)
            addView(tombol, FrameLayout.LayoutParams(-2, -2))
        })

        val alamat = prefs.getString("ip", null)
        if (alamat == null) tanyaAlamat() else tampilkan(alamat)
    }

    private fun tampilkan(alamat: String) {
        val html = """
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=10">
            <body style="margin:0;background:#000">
            <img src="http://$alamat/video" style="width:100vw;height:100vh;object-fit:contain">
            </body>
        """
        web.loadDataWithBaseURL("http://$alamat/", html, "text/html", "utf-8", null)
    }

    private fun tanyaAlamat() {
        val input = EditText(this).apply {
            setText(prefs.getString("ip", "192.168.42.129:8080"))
        }
        AlertDialog.Builder(this)
            .setTitle("Alamat dari IP Webcam")
            .setView(input)
            .setPositiveButton("Sambung") { _, _ ->
                val a = input.text.toString().trim()
                    .removePrefix("http://").trimEnd('/')
                prefs.edit().putString("ip", a).apply()
                tampilkan(a)
            }
            .show()
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }
}
