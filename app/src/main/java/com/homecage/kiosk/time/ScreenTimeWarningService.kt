package com.homecage.kiosk.time

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import com.homecage.kiosk.MainActivity
import com.homecage.kiosk.R
import com.homecage.kiosk.data.KioskPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class ScreenTimeWarningService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var preferences: KioskPreferences
    private lateinit var notificationManager: NotificationManager

    private val checkRunnable = object : Runnable {
        override fun run() {
            checkScreenTime()
            handler.postDelayed(this, CHECK_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        preferences = KioskPreferences(this)
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val foregroundNotification = buildTrackingNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                TRACKING_NOTIFICATION_ID,
                foregroundNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(TRACKING_NOTIFICATION_ID, foregroundNotification)
        }

        handler.removeCallbacks(checkRunnable)
        handler.post(checkRunnable)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(checkRunnable)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun checkScreenTime() {
        val limitMinutes = currentDailyLimitMinutes()
        if (limitMinutes <= 0 || !hasUsageStatsAccess()) return

        val usedMillis = getScreenUsableDurationToday() ?: return
        val remainingMillis = limitMinutes * 60_000L - usedMillis
        val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

        val prefs = getSharedPreferences(WARNING_PREFS, Context.MODE_PRIVATE)
        val tenMinuteSent = prefs.getString(KEY_TEN_MINUTE_DATE, null) == todayKey
        val twoMinuteSent = prefs.getString(KEY_TWO_MINUTE_DATE, null) == todayKey

        if (remainingMillis <= TWO_MINUTES_MS && !twoMinuteSent) {
            prefs.edit()
                .putString(KEY_TEN_MINUTE_DATE, todayKey)
                .putString(KEY_TWO_MINUTE_DATE, todayKey)
                .apply()
            showWarning(
                TWO_MINUTE_NOTIFICATION_ID,
                "Plus que 2 minutes",
                "Il reste environ 2 minutes de temps d'écran aujourd'hui."
            )
        } else if (remainingMillis <= TEN_MINUTES_MS && !tenMinuteSent) {
            prefs.edit().putString(KEY_TEN_MINUTE_DATE, todayKey).apply()
            showWarning(
                TEN_MINUTE_NOTIFICATION_ID,
                "Plus que 10 minutes",
                "Il reste environ 10 minutes de temps d'écran aujourd'hui."
            )
        }
    }

    private fun currentDailyLimitMinutes(): Int {
        val day = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        return if (day == Calendar.SATURDAY || day == Calendar.SUNDAY) {
            preferences.getWeekendScreenLimitMinutes()
        } else {
            preferences.getWeekdayScreenLimitMinutes()
        }
    }

    private fun hasUsageStatsAccess(): Boolean {
        val appOps = getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun getScreenUsableDurationToday(): Long? {
        val now = System.currentTimeMillis()
        val windowStart = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val queryStart = windowStart - 24L * 60L * 60L * 1000L

        return runCatching {
            val manager = getSystemService(UsageStatsManager::class.java)
            val events = manager.queryEvents(queryStart, now)
            val event = UsageEvents.Event()
            var screenInteractive = false
            var deviceUnlocked = false
            var screenUsableSince: Long? = null
            var duration = 0L

            fun updateInterval(timestamp: Long) {
                val shouldCount = screenInteractive && deviceUnlocked
                if (shouldCount && screenUsableSince == null) {
                    screenUsableSince = timestamp
                } else if (!shouldCount && screenUsableSince != null) {
                    val from = screenUsableSince!!
                    val clippedStart = maxOf(from, windowStart)
                    val clippedEnd = minOf(timestamp, now)
                    if (clippedEnd > clippedStart) duration += clippedEnd - clippedStart
                    screenUsableSince = null
                }
            }

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                when (event.eventType) {
                    UsageEvents.Event.SCREEN_INTERACTIVE -> {
                        screenInteractive = true
                        updateInterval(event.timeStamp)
                    }
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                        screenInteractive = false
                        updateInterval(event.timeStamp)
                    }
                    UsageEvents.Event.KEYGUARD_HIDDEN -> {
                        deviceUnlocked = true
                        updateInterval(event.timeStamp)
                    }
                    UsageEvents.Event.KEYGUARD_SHOWN -> {
                        deviceUnlocked = false
                        updateInterval(event.timeStamp)
                    }
                }
            }

            updateInterval(now)
            screenUsableSince?.let { since ->
                val clippedStart = maxOf(since, windowStart)
                if (now > clippedStart) duration += now - clippedStart
            }
            duration
        }.getOrNull()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val trackingChannel = NotificationChannel(
            TRACKING_CHANNEL_ID,
            "Suivi du temps d'écran",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Indique que Homey surveille le temps d'écran quotidien."
            setShowBadge(false)
        }
        val warningChannel = NotificationChannel(
            WARNING_CHANNEL_ID,
            "Avertissements de temps d'écran",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Avertit lorsqu'il reste 10 minutes puis 2 minutes."
            setShowBadge(true)
        }
        notificationManager.createNotificationChannel(trackingChannel)
        notificationManager.createNotificationChannel(warningChannel)
    }

    private fun buildTrackingNotification(): Notification {
        val openHomeyIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, TRACKING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Homey – suivi actif")
            .setContentText("Le temps d'écran quotidien est surveillé.")
            .setContentIntent(openHomeyIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun showWarning(id: Int, title: String, message: String) {
        val notification = Notification.Builder(this, WARNING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setDefaults(Notification.DEFAULT_ALL)
            .setCategory(Notification.CATEGORY_REMINDER)
            .build()
        notificationManager.notify(id, notification)
    }

    private companion object {
        const val TRACKING_CHANNEL_ID = "screen_time_tracking"
        const val WARNING_CHANNEL_ID = "screen_time_warnings"
        const val TRACKING_NOTIFICATION_ID = 4100
        const val TEN_MINUTE_NOTIFICATION_ID = 4101
        const val TWO_MINUTE_NOTIFICATION_ID = 4102
        const val CHECK_INTERVAL_MS = 30_000L
        const val TEN_MINUTES_MS = 10 * 60_000L
        const val TWO_MINUTES_MS = 2 * 60_000L
        const val WARNING_PREFS = "screen_time_warning_state"
        const val KEY_TEN_MINUTE_DATE = "ten_minute_warning_date"
        const val KEY_TWO_MINUTE_DATE = "two_minute_warning_date"
    }
}
