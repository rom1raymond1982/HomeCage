package com.homecage.kiosk.data

import android.content.Context
import android.util.Base64
import com.homecage.kiosk.R
import com.homecage.kiosk.locale.AppLocaleManager
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class KioskPreferences(private val context: Context) {
    private val preferences =
        context.getSharedPreferences("kid_kiosk_preferences", Context.MODE_PRIVATE)
    private val random = SecureRandom()

    init {
        if (!preferences.contains(KEY_PIN_HASH)) {
            setPin(context.getString(R.string.default_pin), isDefault = true)
        }
    }

    fun getAllowedPackages(): Set<String> =
        preferences.getStringSet(KEY_ALLOWED_PACKAGES, emptySet()).orEmpty()

    fun setAllowedPackages(packages: Set<String>) {
        preferences.edit()
            .putStringSet(KEY_ALLOWED_PACKAGES, packages.toSet())
            .apply()
    }

    fun getAllowedWebDomains(): Set<String> =
        preferences.getStringSet(KEY_ALLOWED_WEB_DOMAINS, emptySet()).orEmpty().toSet()

    fun setAllowedWebDomains(domains: Set<String>) {
        preferences.edit()
            .putStringSet(KEY_ALLOWED_WEB_DOMAINS, domains.toSet())
            .apply()
    }

    fun getLastBrowserUrl(): String? =
        preferences.getString(KEY_LAST_BROWSER_URL, null)

    fun setLastBrowserUrl(url: String?) {
        preferences.edit().putString(KEY_LAST_BROWSER_URL, url).apply()
    }

    fun getLastBrowserScrollY(): Int =
        preferences.getInt(KEY_LAST_BROWSER_SCROLL_Y, 0)

    fun setLastBrowserScrollY(scrollY: Int) {
        preferences.edit().putInt(KEY_LAST_BROWSER_SCROLL_Y, scrollY.coerceAtLeast(0)).apply()
    }

    fun getAppLanguageTag(): String =
        AppLocaleManager.getSelectedLanguageTag(context)

    fun setAppLanguageTag(tag: String) {
        AppLocaleManager.setSelectedLanguageTag(context, tag)
    }

    fun getHeadphoneVolumeLimitPercent(): Int =
        preferences.getInt(KEY_HEADPHONE_VOLUME_LIMIT_PERCENT, 70)

    fun setHeadphoneVolumeLimitPercent(percent: Int) {
        preferences.edit()
            .putInt(KEY_HEADPHONE_VOLUME_LIMIT_PERCENT, percent.coerceIn(10, 100))
            .apply()
    }

    fun getDailyScreenLimitMinutes(): Int =
        preferences.getInt(KEY_DAILY_SCREEN_LIMIT_MINUTES, 0)

    fun setDailyScreenLimitMinutes(minutes: Int) {
        preferences.edit()
            .putInt(KEY_DAILY_SCREEN_LIMIT_MINUTES, minutes.coerceIn(0, 720))
            .apply()
    }

    fun getWeekdayScreenLimitMinutes(): Int =
        preferences.getInt(KEY_WEEKDAY_SCREEN_LIMIT_MINUTES, getDailyScreenLimitMinutes())

    fun setWeekdayScreenLimitMinutes(minutes: Int) {
        preferences.edit()
            .putInt(KEY_WEEKDAY_SCREEN_LIMIT_MINUTES, minutes.coerceIn(0, 720))
            .apply()
    }

    fun getWeekendScreenLimitMinutes(): Int =
        preferences.getInt(KEY_WEEKEND_SCREEN_LIMIT_MINUTES, getDailyScreenLimitMinutes())

    fun setWeekendScreenLimitMinutes(minutes: Int) {
        preferences.edit()
            .putInt(KEY_WEEKEND_SCREEN_LIMIT_MINUTES, minutes.coerceIn(0, 720))
            .apply()
    }

    fun getExtraTimeMinutesToday(): Int {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        if (preferences.getString(KEY_EXTRA_TIME_DATE, null) != today) return 0
        return preferences.getInt(KEY_EXTRA_TIME_MINUTES, 0)
    }

    fun grantExtraTimeMinutes(minutes: Int): Int {
        require(minutes in 1..720) { "Extra time must be between 1 and 720 minutes" }
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val current = if (preferences.getString(KEY_EXTRA_TIME_DATE, null) == today) {
            preferences.getInt(KEY_EXTRA_TIME_MINUTES, 0)
        } else 0
        val updated = (current + minutes).coerceAtMost(720)
        preferences.edit()
            .putString(KEY_EXTRA_TIME_DATE, today)
            .putInt(KEY_EXTRA_TIME_MINUTES, updated)
            .apply()
        return updated - current
    }

    fun getExtraAppTimeMinutesToday(packageName: String): Int {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        if (preferences.getString(KEY_EXTRA_APP_TIME_DATE_PREFIX + packageName, null) != today) return 0
        return preferences.getInt(KEY_EXTRA_APP_TIME_MINUTES_PREFIX + packageName, 0)
    }

    fun grantExtraAppTimeMinutes(packageName: String, minutes: Int): Int {
        require(packageName.isNotBlank()) { "Package name is required" }
        require(minutes in 1..120) { "Extra app time must be between 1 and 120 minutes" }
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val dateKey = KEY_EXTRA_APP_TIME_DATE_PREFIX + packageName
        val minutesKey = KEY_EXTRA_APP_TIME_MINUTES_PREFIX + packageName
        val current = if (preferences.getString(dateKey, null) == today) preferences.getInt(minutesKey, 0) else 0
        val updated = (current + minutes).coerceAtMost(720)
        preferences.edit().putString(dateKey, today).putInt(minutesKey, updated).apply()
        return updated - current
    }

    fun resetExtraTimeGrants() {
        val editor = preferences.edit()
            .remove(KEY_EXTRA_TIME_DATE)
            .remove(KEY_EXTRA_TIME_MINUTES)
        preferences.all.keys
            .filter {
                it.startsWith(KEY_EXTRA_APP_TIME_DATE_PREFIX) ||
                    it.startsWith(KEY_EXTRA_APP_TIME_MINUTES_PREFIX)
            }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    fun getDailyAppLimitMinutes(packageName: String): Int =
        preferences.getInt(KEY_APP_DAILY_LIMIT_PREFIX + packageName, 0)

    fun setDailyAppLimitMinutes(packageName: String, minutes: Int) {
        val key = KEY_APP_DAILY_LIMIT_PREFIX + packageName
        if (minutes <= 0) {
            preferences.edit().remove(key).apply()
        } else {
            preferences.edit().putInt(key, minutes.coerceIn(1, 720)).apply()
        }
    }

    fun isLockdownEnabled(): Boolean =
        preferences.getBoolean(KEY_LOCKDOWN_ENABLED, false)

    fun setLockdownEnabled(enabled: Boolean) {
        preferences.edit()
            .putBoolean(KEY_LOCKDOWN_ENABLED, enabled)
            .apply()
    }

    fun markAdminSessionUnlocked(durationMillis: Long = ADMIN_SESSION_DURATION_MS) {
        preferences.edit()
            .putLong(KEY_ADMIN_SESSION_UNTIL, System.currentTimeMillis() + durationMillis)
            .apply()
    }

    fun clearAdminSession() {
        preferences.edit()
            .remove(KEY_ADMIN_SESSION_UNTIL)
            .apply()
    }

    fun isAdminSessionUnlocked(nowMillis: Long = System.currentTimeMillis()): Boolean =
        preferences.getLong(KEY_ADMIN_SESSION_UNTIL, 0L) > nowMillis

    fun isDefaultPin(): Boolean =
        preferences.getBoolean(KEY_IS_DEFAULT_PIN, false)

    fun verifyPin(pin: String): Boolean {
        val salt = preferences.getString(KEY_PIN_SALT, null) ?: return false
        val expectedHash = preferences.getString(KEY_PIN_HASH, null) ?: return false
        val actualHash = hashPin(pin, salt)
        return constantTimeEquals(expectedHash, actualHash)
    }

    fun setPin(pin: String, isDefault: Boolean = false) {
        require(pin.length in 4..12) { "PIN length must be between 4 and 12 digits" }
        require(pin.all { it.isDigit() }) { "PIN must contain only digits" }

        val saltBytes = ByteArray(16)
        random.nextBytes(saltBytes)
        val salt = Base64.encodeToString(saltBytes, Base64.NO_WRAP)
        val hash = hashPin(pin, salt)

        preferences.edit()
            .putString(KEY_PIN_SALT, salt)
            .putString(KEY_PIN_HASH, hash)
            .putBoolean(KEY_IS_DEFAULT_PIN, isDefault)
            .apply()
    }

    private fun hashPin(pin: String, salt: String): String {
        val spec = PBEKeySpec(
            pin.toCharArray(),
            salt.toByteArray(Charsets.UTF_8),
            PIN_HASH_ITERATIONS,
            PIN_HASH_BITS
        )
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec)
        return Base64.encodeToString(key.encoded, Base64.NO_WRAP)
    }

    private fun constantTimeEquals(left: String, right: String): Boolean {
        if (left.length != right.length) return false
        var result = 0
        for (index in left.indices) {
            result = result or (left[index].code xor right[index].code)
        }
        return result == 0
    }

    private companion object {
        const val KEY_ALLOWED_PACKAGES = "allowed_packages"
        const val KEY_ALLOWED_WEB_DOMAINS = "allowed_web_domains"
        const val KEY_LAST_BROWSER_URL = "last_browser_url"
        const val KEY_LAST_BROWSER_SCROLL_Y = "last_browser_scroll_y"
        const val KEY_PIN_SALT = "pin_salt"
        const val KEY_PIN_HASH = "pin_hash"
        const val KEY_IS_DEFAULT_PIN = "is_default_pin"
        const val KEY_ADMIN_SESSION_UNTIL = "admin_session_until"
        const val KEY_LOCKDOWN_ENABLED = "lockdown_enabled"
        const val KEY_HEADPHONE_VOLUME_LIMIT_PERCENT = "headphone_volume_limit_percent"
        const val KEY_DAILY_SCREEN_LIMIT_MINUTES = "daily_screen_limit_minutes"
        const val KEY_WEEKDAY_SCREEN_LIMIT_MINUTES = "weekday_screen_limit_minutes"
        const val KEY_WEEKEND_SCREEN_LIMIT_MINUTES = "weekend_screen_limit_minutes"
        const val KEY_APP_DAILY_LIMIT_PREFIX = "app_daily_limit_minutes_"
        const val KEY_EXTRA_APP_TIME_DATE_PREFIX = "extra_app_time_date_"
        const val KEY_EXTRA_APP_TIME_MINUTES_PREFIX = "extra_app_time_minutes_"
        const val KEY_EXTRA_TIME_DATE = "extra_time_date"
        const val KEY_EXTRA_TIME_MINUTES = "extra_time_minutes"
        const val ADMIN_SESSION_DURATION_MS = 5 * 60 * 1000L
        const val PIN_HASH_ITERATIONS = 80_000
        const val PIN_HASH_BITS = 256
    }
}
