package com.homecage.kiosk.time

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExtraTimeGrant(
    val dateKey: String,
    val minutes: Int,
    val grantedAtMillis: Long
)

object ExtraTimeHistory {
    private const val PREFS_NAME = "homey_extra_time_history"
    private const val ENTRY_PREFIX = "grant_"
    private const val RETENTION_DAYS = 30L

    fun recordGrant(context: Context, minutes: Int) {
        if (minutes <= 0) return
        val now = System.currentTimeMillis()
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .putString(ENTRY_PREFIX + now, "$date|$minutes|$now")
        val cutoff = now - RETENTION_DAYS * 24L * 60L * 60L * 1000L
        prefs.all.keys
            .filter { it.startsWith(ENTRY_PREFIX) }
            .filter { it.removePrefix(ENTRY_PREFIX).toLongOrNull()?.let { timestamp -> timestamp < cutoff } ?: true }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    fun getRecentGrants(context: Context, days: Int = 7): List<ExtraTimeGrant> {
        val cutoffDate = java.util.Calendar.getInstance().apply {
            add(java.util.Calendar.DAY_OF_YEAR, -days.coerceIn(1, 30) + 1)
        }.time
        val cutoffKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cutoffDate)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.all.entries.mapNotNull { (key, value) ->
            if (!key.startsWith(ENTRY_PREFIX) || value !is String) return@mapNotNull null
            val parts = value.split("|")
            if (parts.size != 3 || parts[0] < cutoffKey) return@mapNotNull null
            val minutes = parts[1].toIntOrNull() ?: return@mapNotNull null
            val timestamp = parts[2].toLongOrNull() ?: return@mapNotNull null
            ExtraTimeGrant(parts[0], minutes, timestamp)
        }.sortedByDescending { it.grantedAtMillis }
    }
}
