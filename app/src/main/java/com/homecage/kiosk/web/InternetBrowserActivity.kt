package com.homecage.kiosk.web

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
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
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    if (!request.isForMainFrame) return false

                    val allowed = WebDomainPolicy.isAllowedUrl(
                        request.url.toString(),
                        allowedDomainsForTest
                    )
                    if (!allowed) {
                        Toast.makeText(
                            this@InternetBrowserActivity,
                            "Site bloqué : domaine non autorisé",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    return !allowed
                }

                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    val url = request.url.toString()
                    val scheme = request.url.scheme?.lowercase()

                    // Leave non-network schemes (for example data: and blob:) to WebView.
                    if (scheme != "http" && scheme != "https") return null

                    if (WebDomainPolicy.isAllowedUrl(url, allowedDomainsForTest)) {
                        return null
                    }

                    // Empty 403 response: do not fetch resources from non-whitelisted hosts.
                    return WebResourceResponse(
                        "text/plain",
                        "UTF-8",
                        403,
                        "Blocked by Homey allowlist",
                        mapOf("Cache-Control" to "no-store"),
                        ByteArrayInputStream(ByteArray(0))
                    )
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
