package com.ghost2.control

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout

/* Chota chrome page (2026-12-31): app ke andar hi ek chhota
   browser. Owner ke bolne par koi bhi page yahan khulta hai,
   aur usi page par kaam hota rehta hai — alag app kholne ki
   zarurat nahi. Paisa/bank/password wale page yahan bhi band. */
class WebViewActivity : Activity() {

    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent?.getStringExtra("url")?.trim().orEmpty()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#14101F"))
        }
        // Chhoti address bar (chota chrome)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 16, 16, 16)
        }
        val addr = EditText(this).apply {
            setText(url)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            hint = "Address"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        bar.addView(addr, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(Button(this).apply {
            text = "Go"
            setOnClickListener { load(addr.text.toString().trim()) }
        })
        bar.addView(Button(this).apply {
            text = "Owner Chrome"
            setOnClickListener {
                val u = addr.text.toString().trim()
                if (u.isNotEmpty()) {
                    try {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(u))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) { /* koi browser nahi */ }
                }
            }
        })
        root.addView(bar)
        web = WebView(this)
        root.addView(web, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        web.settings.javaScriptEnabled = true
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        if (url.isNotEmpty()) load(url)
    }

    private fun load(raw: String) {
        val uri = try { Uri.parse(raw) } catch (e: Exception) { null }
        if (uri == null || (uri.scheme != "http" && uri.scheme != "https")
            || uri.host.isNullOrEmpty()) {
            return
        }
        val host = uri.host?.lowercase() ?: ""
        if (Regex("(pay|bank|wallet|upi|password|finance|loan|credit|debit)")
                .containsMatchIn(host)) {
            return
        }
        web.loadUrl(raw)
    }

    override fun onDestroy() {
        try { web.destroy() } catch (e: Exception) {}
        super.onDestroy()
    }
}
