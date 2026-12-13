package com.homecage.kiosk.time

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.homecage.kiosk.data.KioskPreferences

class ScreenTimeBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        val preferences = KioskPreferences(context)
        val hasScreenLimit =
            preferences.getWeekdayScreenLimitMinutes() > 0 ||
            preferences.getWeekendScreenLimitMinutes() > 0
        val hasEmailReport = EmailReportSettings.isConfigured(context)

        if (!hasScreenLimit && !hasEmailReport) return

        val serviceIntent = Intent(context, ScreenTimeWarningService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (_: Exception) {
            // Homey can retry when the user next opens the app.
        }
    }
}
