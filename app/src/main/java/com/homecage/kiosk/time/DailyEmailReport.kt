package com.homecage.kiosk.time

import android.content.Context
import com.homecage.kiosk.data.KioskPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object DailyEmailReport {
    fun buildHtml(context: Context, screenMillis: Long, appDurations: Map<String, Long>): String {
        val preferences = KioskPreferences(context)
        val day = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        val capMinutes = if (day == Calendar.SATURDAY || day == Calendar.SUNDAY) {
            preferences.getWeekendScreenLimitMinutes()
        } else {
            preferences.getWeekdayScreenLimitMinutes()
        }
        val date = SimpleDateFormat("EEEE d MMMM yyyy", Locale.FRANCE).format(Date())
        val allowed = preferences.getAllowedPackages()
        val topApps = appDurations.entries
            .filter { it.key in allowed && it.value > 0L }
            .sortedByDescending { it.value }
            .take(10)

        fun duration(value: Long): String {
            val minutes = (value / 60_000L).toInt()
            val hours = minutes / 60
            val remainder = minutes % 60
            return if (hours > 0) "${hours} h ${remainder.toString().padStart(2, '0')}" else "${remainder} min"
        }

        val appRows = if (topApps.isEmpty()) {
            "<tr><td colspan=\"2\">Aucune application autorisée utilisée.</td></tr>"
        } else {
            topApps.joinToString("") { entry ->
                val label = runCatching {
                    val info = context.packageManager.getApplicationInfo(entry.key, 0)
                    context.packageManager.getApplicationLabel(info).toString()
                }.getOrDefault(entry.key)
                "<tr><td>${escape(label)}</td><td style=\"text-align:right\">${duration(entry.value)}</td></tr>"
            }
        }

        val capText = if (capMinutes > 0) {
            "${duration(screenMillis)} sur ${capMinutes} min"
        } else {
            duration(screenMillis)
        }

        return """
            <html><body style="font-family:Arial,sans-serif;color:#263238;background:#f5f8fb;padding:18px">
              <div style="max-width:620px;margin:auto;background:#ffffff;border-radius:16px;padding:22px">
                <div style="font-size:12px;letter-spacing:1px;color:#607d8b">HOMEY · RAPPORT QUOTIDIEN</div>
                <h2 style="margin-bottom:4px">Activité du téléphone</h2>
                <div style="color:#607d8b;margin-bottom:22px">${escape(date)}</div>
                <div style="background:#eaf4fb;border-radius:12px;padding:18px;margin-bottom:22px">
                  <div style="font-size:13px;color:#607d8b">Temps d'écran</div>
                  <div style="font-size:30px;font-weight:bold;margin:5px 0">${duration(screenMillis)}</div>
                  <div style="font-size:13px;color:#607d8b">${escape(capText)}</div>
                </div>
                <h3>Applications les plus utilisées</h3>
                <table style="width:100%;border-collapse:collapse">
                  $appRows
                </table>
                <p style="font-size:12px;color:#78909c;margin-top:24px">
                  Rapport généré automatiquement par Homey. Le temps d'écoute Deezer écran éteint n'est pas encore comptabilisé.
                </p>
              </div>
            </body></html>
        """.trimIndent()
    }

    private fun escape(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
}
