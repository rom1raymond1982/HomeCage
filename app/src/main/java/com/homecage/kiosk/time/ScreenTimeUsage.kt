package com.homecage.kiosk.time

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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

    private fun getRawAppForegroundDurationsToday(context: Context): Map<String, Long>? {
        if (!hasUsageStatsAccess(context)) return null

        val now = System.currentTimeMillis()
        val dayStart = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        return runCatching {
            val manager = context.getSystemService(UsageStatsManager::class.java)
                ?: return@runCatching null
            val events = manager.queryEvents(dayStart, now)
            val event = UsageEvents.Event()
            val durations = mutableMapOf<String, Long>()
            val resumedActivities = mutableMapOf<String, MutableSet<String>>()
            val foregroundSince = mutableMapOf<String, Long>()

            fun addInterval(packageName: String, from: Long, until: Long) {
                if (until > from) {
                    durations[packageName] = (durations[packageName] ?: 0L) + (until - from)
                }
            }

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val packageName = event.packageName.orEmpty()
                if (packageName.isBlank()) continue

                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val activityName = event.className ?: packageName
                    val activeForPackage = resumedActivities.getOrPut(packageName) { mutableSetOf() }
                    when (event.eventType) {
                        UsageEvents.Event.ACTIVITY_RESUMED -> {
                            val wasEmpty = activeForPackage.isEmpty()
                            activeForPackage.add(activityName)
                            if (wasEmpty && activeForPackage.isNotEmpty()) {
                                foregroundSince[packageName] = event.timeStamp
                            }
                        }
                        UsageEvents.Event.ACTIVITY_PAUSED -> {
                            activeForPackage.remove(activityName)
                            if (activeForPackage.isEmpty()) {
                                resumedActivities.remove(packageName)
                                foregroundSince.remove(packageName)?.let { started ->
                                    addInterval(packageName, started, event.timeStamp)
                                }
                            }
                        }
                    }
                } else {
                    when (event.eventType) {
                        UsageEvents.Event.MOVE_TO_FOREGROUND ->
                            foregroundSince[packageName] = event.timeStamp
                        UsageEvents.Event.MOVE_TO_BACKGROUND ->
                            foregroundSince.remove(packageName)?.let { started ->
                                addInterval(packageName, started, event.timeStamp)
                            }
                    }
                }
            }

            foregroundSince.forEach { (packageName, started) ->
                addInterval(packageName, started, now)
            }
            durations
        }.getOrNull()
    }

    fun getAppForegroundDurationsToday(context: Context): Map<String, Long>? {
        val raw = getRawAppForegroundDurationsToday(context) ?: return null
        val today = todayKey()
        val baseline = context.getSharedPreferences(BASELINE_PREFS, Context.MODE_PRIVATE)
        val baselineIsToday = baseline.getString(KEY_BASELINE_DATE, null) == today
        val deezerPackage = listOf("deezer.android.app", "com.deezer.android.app")
            .firstOrNull { packageName ->
                runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.isSuccess
            } ?: "deezer.android.app"
        val audioMillis = getDeezerBackgroundPlaybackMillis(context)
        val packages = raw.keys + deezerPackage
        return packages.mapNotNull { packageName ->
            val rawMillis = (raw[packageName] ?: 0L) +
                if (packageName == deezerPackage) audioMillis else 0L
            val startAt = if (baselineIsToday) {
                baseline.getLong(KEY_BASELINE_APP_PREFIX + packageName, 0L)
            } else 0L
            val elapsed = (rawMillis - startAt).coerceAtLeast(0L)
            if (elapsed > 0L) packageName to elapsed else null
        }.toMap()
    }

    fun addDeezerBackgroundPlaybackMillis(context: Context, packageName: String, millis: Long) {
        if (millis <= 0L) return
        val prefs = context.getSharedPreferences(PLAYBACK_PREFS, Context.MODE_PRIVATE)
        val today = todayKey()
        val current = if (prefs.getString(KEY_PLAYBACK_DATE, null) == today) {
            prefs.getLong(KEY_DEEZER_BACKGROUND_MILLIS_PREFIX + packageName, 0L)
        } else 0L
        prefs.edit()
            .putString(KEY_PLAYBACK_DATE, today)
            .putLong(KEY_DEEZER_BACKGROUND_MILLIS_PREFIX + packageName, current + millis)
            .apply()
    }

    private fun getDeezerBackgroundPlaybackMillis(context: Context): Long {
        val prefs = context.getSharedPreferences(PLAYBACK_PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_PLAYBACK_DATE, null) != todayKey()) return 0L
        return listOf("deezer.android.app", "com.deezer.android.app")
            .sumOf { prefs.getLong(KEY_DEEZER_BACKGROUND_MILLIS_PREFIX + it, 0L) }
    }

    fun resetTodayCounters(context: Context) {
        val rawApps = getRawAppForegroundDurationsToday(context).orEmpty()
        val rawScreen = getRawScreenUsableDurationToday(context) ?: 0L
        val baseline = context.getSharedPreferences(BASELINE_PREFS, Context.MODE_PRIVATE)
        val editor = baseline.edit().clear()
            .putString(KEY_BASELINE_DATE, todayKey())
            .putLong(KEY_BASELINE_SCREEN_MILLIS, rawScreen)
        rawApps.forEach { (packageName, millis) ->
            editor.putLong(KEY_BASELINE_APP_PREFIX + packageName, millis)
        }
        editor.apply()
        context.getSharedPreferences(PLAYBACK_PREFS, Context.MODE_PRIVATE)
            .edit().clear().apply()
    }

    fun getScreenUsableDurationToday(context: Context): Long? {
        val raw = getRawScreenUsableDurationToday(context) ?: return null
        val baseline = context.getSharedPreferences(BASELINE_PREFS, Context.MODE_PRIVATE)
        val baselineMillis = if (baseline.getString(KEY_BASELINE_DATE, null) == todayKey()) {
            baseline.getLong(KEY_BASELINE_SCREEN_MILLIS, 0L)
        } else 0L
        return (raw - baselineMillis).coerceAtLeast(0L)
    }

    private fun todayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private const val BASELINE_PREFS = "screen_time_usage_baseline"
    private const val KEY_BASELINE_DATE = "baseline_date"
    private const val KEY_BASELINE_SCREEN_MILLIS = "baseline_screen_millis"
    private const val KEY_BASELINE_APP_PREFIX = "baseline_app_"
    private const val PLAYBACK_PREFS = "screen_time_playback_usage"
    private const val KEY_PLAYBACK_DATE = "playback_date"
    private const val KEY_DEEZER_BACKGROUND_MILLIS_PREFIX = "deezer_background_millis_"

    private fun getRawScreenUsableDurationToday(context: Context): Long? {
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
