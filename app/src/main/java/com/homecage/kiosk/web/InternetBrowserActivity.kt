package com.homecage.kiosk.web

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import android.net.http.SslError
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.homecage.kiosk.data.KioskPreferences
import java.io.ByteArrayInputStream

class InternetBrowserActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var addressInput: EditText
    private lateinit var preferences: KioskPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferences = KioskPreferences(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(255, 249, 243))
            setPadding(dp(10), dp(10), dp(10), dp(8))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val close = Button(this).apply {
            text = "Fermer"
            setAllCaps(false)
            setOnClickListener { finish() }
        }
        addressInput = EditText(this).apply {
            hint = "https://exemple.fr"
            singleLine = true
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
        }
        val go = Button(this).apply {
            text = "OK"
            setAllCaps(false)
            setOnClickListener { loadAddress() }
        }
        header.addView(close)
        header.addView(addressInput, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginStart = dp(6)
        })
        header.addView(go)

        webView = WebView(this)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            loadsImagesAutomatically = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false)
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return true
                if (!WebDomainPolicy.isAllowedUrl(url, preferences.getAllowedWebDomains())) {
                    showBlockedMessage()
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString() ?: return blockedResponse()
                if (!WebDomainPolicy.isAllowedUrl(url, preferences.getAllowedWebDomains())) {
                    return blockedResponse()
                }
                return null
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                handler?.cancel()
            }
        }
        webView.setDownloadListener { _, _, _, _, _ ->
            Toast.makeText(this, "Téléchargements bloqués", Toast.LENGTH_SHORT).show()
        }

        root.addView(header, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(webView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
        enterImmersiveMode()
        addressInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO) {
                loadAddress()
                true
            } else false
        }
        if (preferences.getAllowedWebDomains().isEmpty()) {
            Toast.makeText(this, "Aucun site n'est autorisé pour le moment.", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadAddress() {
        var url = addressInput.text.toString().trim()
        if (url.isBlank()) return
        if (!url.contains("://")) url = "https://$url"
        if (!WebDomainPolicy.isAllowedUrl(url, preferences.getAllowedWebDomains())) {
            showBlockedMessage()
            return
        }
        addressInput.setText(url)
        webView.loadUrl(url)
    }

    private fun showBlockedMessage() {
        runOnUiThread {
            Toast.makeText(this, "Site non autorisé par HomeCage.", Toast.LENGTH_LONG).show()
        }
    }

    private fun blockedResponse() = WebResourceResponse(
        "text/plain",
        "UTF-8",
        403,
        "Blocked by HomeCage",
        mapOf("Cache-Control" to "no-store"),
        ByteArrayInputStream("Blocked".toByteArray())
    )

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else finish()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
        super.onDestroy()
    }

    private fun enterImmersiveMode() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
