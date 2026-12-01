package com.homecage.kiosk.web

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class InternetBrowserActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "Navigateur en préparation"
            textSize = 20f
            setPadding(32, 32, 32, 32)
        })
    }
}
