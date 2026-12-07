package com.homecage.kiosk.time

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.util.Calendar

/**
 * Single source of truth for the screen-on and unlocked usage calculation.
 * Both the Admin screen and the background warning service use this class.
 */
object ScreenTimeUsage {

    fun hasUsageStatsAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        @Suppress("DEPRECATION")
        return appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    fun getScreenUsableDurationToday(context: Context): Long? {
        if (!hasUsageStatsAccess(context)) return null

        val now = System.currentTimeMillis()
        val windowStart = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val queryStart = windowStart - 24L * 60L * 60L * 1000L

        return runCatching {
            val manager = context.getSystemService(UsageStatsManager::class.java)
                ?: return@runCatching null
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
}
