package com.homecage.kiosk.time

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class DailyScreenTimeRecord(
    val dateKey: String,
    val durationMillis: Long
)

/**
 * Keeps daily snapshots of the screen-on and unlocked duration.
 * A snapshot is refreshed by the monitoring service and when the Admin screen is opened.
 */
object ScreenTimeHistory {
    private const val PREFS_NAME = "screen_time_history"
    private const val DATE_PREFIX = "day_"
    private const val APP_DATE_PREFIX = "app_"
    private const val RETENTION_DAYS = 30

    fun saveToday(context: Context, durationMillis: Long) {
        val today = dateKey(Calendar.getInstance().time)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit().putLong(DATE_PREFIX + today, durationMillis.coerceAtLeast(0L))

        val cutoff = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -RETENTION_DAYS)
        }.time
        val cutoffKey = dateKey(cutoff)
        prefs.all.keys
            .filter { it.startsWith(DATE_PREFIX) && it.removePrefix(DATE_PREFIX) < cutoffKey }
            .forEach { editor.remove(it) }

        editor.apply()
    }

    fun saveTodayAppDurations(context: Context, durations: Map<String, Long>) {
        val today = dateKey(Calendar.getInstance().time)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prefix = APP_DATE_PREFIX + today + "_"
        val editor = prefs.edit()

        prefs.all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
        durations.forEach { (packageName, duration) ->
            if (packageName.isNotBlank()) {
                editor.putLong(prefix + packageName, duration.coerceAtLeast(0L))
            }
        }

        val cutoff = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -RETENTION_DAYS)
        }.time
        val cutoffKey = dateKey(cutoff)
        prefs.all.keys
            .filter { it.startsWith(APP_DATE_PREFIX) }
            .filter { key ->
                key.removePrefix(APP_DATE_PREFIX).take(10) < cutoffKey
            }
            .forEach { editor.remove(it) }

        editor.apply()
    }

    fun clearAll(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    fun getRecentAppTotals(context: Context, days: Int = 7): Map<String, Long> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val totals = mutableMapOf<String, Long>()
        val calendar = Calendar.getInstance()

        repeat(days.coerceIn(1, RETENTION_DAYS)) {
            val date = dateKey(calendar.time)
            val prefix = APP_DATE_PREFIX + date + "_"
            prefs.all.forEach { (key, value) ->
                if (key.startsWith(prefix) && value is Long) {
                    val packageName = key.removePrefix(prefix)
                    totals[packageName] = (totals[packageName] ?: 0L) + value
                }
            }
            calendar.add(Calendar.DAY_OF_YEAR, -1)
        }
        return totals
    }

    fun getRecentRecords(context: Context, days: Int = 7): List<DailyScreenTimeRecord> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val calendar = Calendar.getInstance()
        val records = mutableListOf<DailyScreenTimeRecord>()

        repeat(days.coerceIn(1, RETENTION_DAYS)) {
            val key = dateKey(calendar.time)
            val preferenceKey = DATE_PREFIX + key
            if (prefs.contains(preferenceKey)) {
                records += DailyScreenTimeRecord(
                    dateKey = key,
                    durationMillis = prefs.getLong(preferenceKey, 0L)
                )
            }
            calendar.add(Calendar.DAY_OF_YEAR, -1)
        }
        return records
    }

    private fun dateKey(date: Date): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date)
}
