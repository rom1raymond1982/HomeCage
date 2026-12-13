package com.homecage.kiosk.web

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.text.method.PasswordTransformationMethod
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
import com.homecage.kiosk.data.KioskPreferences
import java.io.ByteArrayInputStream

class InternetBrowserActivity : Activity() {

    private val preferences by lazy { KioskPreferences(this) }
    private var browserWebView: WebView? = null
    private var addressInput: EditText? = null
    private var restoreScrollY = 0
    private var restoringSavedPage = false

    private fun allowedDomains(): Set<String> = preferences.getAllowedWebDomains()

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The launcher runs immersive kiosk mode. Restore normal insets for the browser
        // so its address bar and controls are not laid out underneath the system bars.
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE

        val savedUrl = preferences.getLastBrowserUrl()
        restoreScrollY = preferences.getLastBrowserScrollY()
        restoringSavedPage = !savedUrl.isNullOrBlank() &&
            WebDomainPolicy.isAllowedUrl(savedUrl, allowedDomains())

        val addressField = EditText(this).apply {
            hint = "Adresse du site"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            if (restoringSavedPage) setText(savedUrl)
        }
        addressInput = addressField

        val webView = WebView(this).apply {
            browserWebView = this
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
                ): Boolean = false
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
                        WebDomainPolicy.isAllowedUrl(url, allowedDomains())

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
                    return !allowed
                }

                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    val url = request.url.toString()
                    val scheme = request.url.scheme?.lowercase()

                    if (scheme != "http" && scheme != "https") return null

                    if (WebDomainPolicy.isAllowedUrl(url, allowedDomains())) {
                        return null
                    }

                    return WebResourceResponse(
                        "text/plain",
                        "UTF-8",
                        403,
                        "Blocked by Homey allowlist",
                        mapOf("Cache-Control" to "no-store"),
                        ByteArrayInputStream(ByteArray(0))
                    )
                }

                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    addressInput?.setText(url)
                    preferences.setLastBrowserUrl(url)

                    if (restoringSavedPage) {
                        val y = restoreScrollY
                        restoringSavedPage = false
                        view.post { view.scrollTo(0, y) }
                    } else {
                        preferences.setLastBrowserScrollY(0)
                    }
                }

                override fun onReceivedSslError(
                    view: WebView,
                    handler: SslErrorHandler,
                    error: android.net.http.SslError
                ) {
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
            var address = addressField.text.toString().trim()
            if (address.isBlank()) return
            if (!address.contains("://")) address = "https://$address"

            val uri = runCatching { android.net.Uri.parse(address) }.getOrNull()
            if (uri == null || uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) {
                Toast.makeText(this, "Adresse invalide", Toast.LENGTH_SHORT).show()
                return
            }

            if (!WebDomainPolicy.isAllowedUrl(uri.toString(), allowedDomains())) {
                Toast.makeText(this, "Site bloqué : domaine non autorisé", Toast.LENGTH_SHORT).show()
                return
            }

            restoringSavedPage = false
            restoreScrollY = 0
            preferences.setLastBrowserScrollY(0)
            webView.loadUrl(uri.toString())
        }

        val goButton = Button(this).apply {
            text = "Aller"
            setOnClickListener { navigate() }
        }

        addressField.setOnEditorActionListener { _, actionId, _ ->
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
            setPadding(dp(8), dp(6), dp(8), dp(6))
            addView(addressField, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(goButton)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(0, dp(8), 0, dp(4))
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

        // Do not display the browser until the parental PIN has been validated.
        requestParentalPin {
            setContentView(root)
            if (restoringSavedPage && !savedUrl.isNullOrBlank()) {
                webView.loadUrl(savedUrl)
            }
        }
    }

    private fun requestParentalPin(onAuthorized: () -> Unit) {
        val input = EditText(this).apply {
            hint = "PIN parental"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true)
            transformationMethod = PasswordTransformationMethod.getInstance()
        }
        var authorized = false
        val dialog = AlertDialog.Builder(this)
            .setTitle("Accès Internet")
            .setMessage("Saisis le PIN parental pour continuer.")
            .setView(input)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Valider", null)
            .create()

        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnShowListener {
            val validateButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            validateButton.setOnClickListener {
                val pin = input.text.toString()
                if (pin.length !in 4..12 || pin.any { !it.isDigit() }) {
                    input.error = "Saisis un code de 4 à 12 chiffres"
                    return@setOnClickListener
                }

                validateButton.isEnabled = false
                input.isEnabled = false
                Thread {
                    val result = runCatching { preferences.verifyPin(pin) }
                    runOnUiThread {
                        if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                        validateButton.isEnabled = true
                        input.isEnabled = true
                        when {
                            result.isFailure -> {
                                Toast.makeText(
                                    this,
                                    "Erreur lors de la vérification du PIN",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            result.getOrDefault(false) -> {
                                authorized = true
                                dialog.dismiss()
                                onAuthorized()
                            }
                            else -> input.error = "PIN incorrect"
                        }
                    }
                }.start()
            }
        }
        dialog.setOnDismissListener {
            if (!authorized && !isFinishing) finish()
        }
        dialog.show()
        // Reapply after the dialog attaches the EditText: some device keyboards/themes
        // reset the transformation while the dialog is being created.
        input.transformationMethod = PasswordTransformationMethod.getInstance()
    }

    override fun onBackPressed() {
        val webView = browserWebView
        if (webView != null && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onPause() {
        browserWebView?.let { view ->
            view.url?.let { url ->
                if (WebDomainPolicy.isAllowedUrl(url, allowedDomains())) {
                    preferences.setLastBrowserUrl(url)
                    preferences.setLastBrowserScrollY(view.scrollY)
                }
            }
        }
        super.onPause()
    }

    override fun onDestroy() {
        browserWebView = null
        addressInput = null
        super.onDestroy()
    }
}
