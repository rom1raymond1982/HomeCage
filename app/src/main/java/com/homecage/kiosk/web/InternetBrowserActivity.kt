package com.homecage.kiosk.web

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import java.io.ByteArrayInputStream

class InternetBrowserActivity : Activity() {

    // Temporary test list. This will move to parent-managed preferences in Admin.
    private val allowedDomainsForTest = setOf("example.com", "wikipedia.org")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val addressInput = EditText(this).apply {
            hint = "Adresse du site"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setText("https://example.com")
        }

        val webView = WebView(this).apply {
            settings.apply {
                javaScriptEnabled = false
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }

            webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: android.os.Message?
                ): Boolean {
                    // Do not create pop-up or secondary browser windows.
                    return false
                }
            }

            setDownloadListener { _, _, _, _, _ ->
                Toast.makeText(
                    this@InternetBrowserActivity,
                    "Téléchargement bloqué",
                    Toast.LENGTH_SHORT
                ).show()
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    if (!request.isForMainFrame) return false

                    val url = request.url.toString()
                    val scheme = request.url.scheme?.lowercase()
                    val allowed = scheme in listOf("http", "https") &&
                        WebDomainPolicy.isAllowedUrl(url, allowedDomainsForTest)

                    if (!allowed) {
                        val message = if (scheme == "http" || scheme == "https") {
                            "Site bloqué : domaine non autorisé"
                        } else {
                            "Lien externe bloqué"
                        }
                        Toast.makeText(
                            this@InternetBrowserActivity,
                            message,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    // Never hand unsupported schemes (intent:, mailto:, tel:, etc.)
                    // to Android or another installed application.
                    return !allowed
                }

                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    val url = request.url.toString()
                    val scheme = request.url.scheme?.lowercase()

                    // Non-network subresources such as data: and blob: remain local to WebView.
                    if (scheme != "http" && scheme != "https") return null

                    if (WebDomainPolicy.isAllowedUrl(url, allowedDomainsForTest)) {
                        return null
                    }

                    // Also checks redirected/main-frame HTTP(S) requests where WebView
                    // invokes this callback, not just images, scripts and stylesheets.
                    return WebResourceResponse(
                        "text/plain",
                        "UTF-8",
                        403,
                        "Blocked by Homey allowlist",
                        mapOf("Cache-Control" to "no-store"),
                        ByteArrayInputStream(ByteArray(0))
                    )
                }

                override fun onReceivedSslError(
                    view: WebView,
                    handler: SslErrorHandler,
                    error: android.net.http.SslError
                ) {
                    // Never let the user bypass an invalid or untrusted certificate.
                    handler.cancel()
                    Toast.makeText(
                        this@InternetBrowserActivity,
                        "Connexion sécurisée refusée",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        fun navigate() {
            var address = addressInput.text.toString().trim()
            if (address.isBlank()) return
            if (!address.contains("://")) address = "https://$address"

            val uri = runCatching { android.net.Uri.parse(address) }.getOrNull()
            if (uri == null || uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) {
                Toast.makeText(this, "Adresse invalide", Toast.LENGTH_SHORT).show()
                return
            }

            if (!WebDomainPolicy.isAllowedUrl(uri.toString(), allowedDomainsForTest)) {
                Toast.makeText(this, "Site bloqué : domaine non autorisé", Toast.LENGTH_SHORT).show()
                return
            }

            webView.loadUrl(uri.toString())
        }

        val goButton = Button(this).apply {
            text = "Aller"
            setOnClickListener { navigate() }
        }

        addressInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                navigate()
                true
            } else {
                false
            }
        }

        val addressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 4, 8, 4)
            addView(addressInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(goButton)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(addressRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            addView(webView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ))
        }

        setContentView(root)
        webView.loadUrl("https://example.com")
    }
}
