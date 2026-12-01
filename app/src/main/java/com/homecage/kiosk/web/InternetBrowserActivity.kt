package com.homecage.kiosk.web

import android.app.Activity
import android.os.Bundle
import android.webkit.WebView

class InternetBrowserActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(WebView(this))
    }
}
