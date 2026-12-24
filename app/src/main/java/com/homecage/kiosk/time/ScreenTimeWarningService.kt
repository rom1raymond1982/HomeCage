package com.homecage.kiosk.time

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.homecage.kiosk.MainActivity
import com.homecage.kiosk.admin.KioskPolicyManager
import com.homecage.kiosk.R
import com.homecage.kiosk.data.KioskPreferences
import com.homecage.kiosk.time.ScreenTimeUsage
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ScreenTimeWarningService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var preferences: KioskPreferences
    private lateinit var policyManager: KioskPolicyManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var audioManager: AudioManager
    private val emailExecutor = Executors.newSingleThreadExecutor()
    private var lastPlaybackCheckElapsedRealtime = 0L
    private var wasDeezerPlayingWithScreenOff = false
    private val emailSendInFlight = AtomicBoolean(false)

    private val checkRunnable = object : Runnable {
        override fun run() {
            Log.e(TAG, "DIAG: checkRunnable tick; service instance=" + this@ScreenTimeWarningService.hashCode())
            checkScreenTime()
            handler.postDelayed(this, CHECK_INTERVAL_MS)
        }
    }

    private val volumeCheckRunnable = object : Runnable {
        override fun run() {
            enforceHeadphoneVolumeLimit()
            handler.postDelayed(this, VOLUME_CHECK_INTERVAL_MS)
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            handler.post { enforceHeadphoneVolumeLimit() }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            handler.post { enforceHeadphoneVolumeLimit() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.e(TAG, "DIAG: onCreate entered")
        preferences = KioskPreferences(this)
        policyManager = KioskPolicyManager(this)
        notificationManager = getSystemService(NotificationManager::class.java)
        audioManager = getSystemService(AudioManager::class.java)
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, handler)
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.e(TAG, "DIAG: onStartCommand entered; startId=" + startId)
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
        handler.removeCallbacks(volumeCheckRunnable)
        handler.post(volumeCheckRunnable)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(checkRunnable)
        handler.removeCallbacks(volumeCheckRunnable)
        audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        emailExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun enforceHeadphoneVolumeLimit() {
        val outputDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val headphonesConnected = outputDevices.any { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_HEARING_AID -> true
                else -> {
                    val isBleHeadset = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    val name = device.productName.toString().lowercase(Locale.ROOT)
                    val looksLikeHeadphones = listOf(
                        "headphone", "headset", "earphone", "earbud", "buds", "airpod",
                        "freebuds", "jabra", "quietcomfort", "casque", "écouteur", "ecouteur",
                        "wh-", "wf-"
                    ).any(name::contains)
                    val looksLikeSpeaker = listOf(
                        "speaker", "soundbar", "enceinte", "haut-parleur"
                    ).any(name::contains)
                    val isNamedHeadset =
                        device.type in setOf(
                            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                            AudioDeviceInfo.TYPE_USB_DEVICE
                        ) && looksLikeHeadphones && !looksLikeSpeaker
                    isBleHeadset || isNamedHeadset
                }
            }
        }
        if (!headphonesConnected) return

        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maxVolume <= 0) return
        val allowedVolume = (maxVolume * preferences.getHeadphoneVolumeLimitPercent() / 100f)
            .roundToInt()
            .coerceIn(1, maxVolume)
        val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (currentVolume > allowedVolume) {
            runCatching {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, allowedVolume, 0)
            }
        }
    }

    private fun updateDeezerBackgroundPlayback(allowedPackages: Set<String>) {
        val now = SystemClock.elapsedRealtime()
        val powerManager = getSystemService(PowerManager::class.java)
        val screenIsOff = powerManager != null && !powerManager.isInteractive
        val deezerPackage = listOf("deezer.android.app", "com.deezer.android.app")
            .firstOrNull { it in allowedPackages }
        val isPlayingInBackground =
            screenIsOff && deezerPackage != null && audioManager.isMusicActive

        if (lastPlaybackCheckElapsedRealtime > 0L &&
            wasDeezerPlayingWithScreenOff &&
            deezerPackage != null
        ) {
            val elapsed = (now - lastPlaybackCheckElapsedRealtime)
                .coerceIn(0L, CHECK_INTERVAL_MS * 2)
            ScreenTimeUsage.addDeezerBackgroundPlaybackMillis(this, deezerPackage, elapsed)
        }
        lastPlaybackCheckElapsedRealtime = now
        wasDeezerPlayingWithScreenOff = isPlayingInBackground
    }

    private fun checkScreenTime() {
        enforceHeadphoneVolumeLimit()
        if (!hasUsageStatsAccess()) {
            Log.e(TAG, "Usage access unavailable; app limits cannot be evaluated.")
            return
        }

        val allowedPackages = preferences.getAllowedPackages()
        updateDeezerBackgroundPlayback(allowedPackages)
        val usedMillis = getScreenUsableDurationToday()
        usedMillis?.let { ScreenTimeHistory.saveToday(this, it) }
        val appDurations = ScreenTimeUsage.getAppForegroundDurationsToday(this)
        appDurations?.let { ScreenTimeHistory.saveTodayAppDurations(this, it) }
        if (usedMillis != null) maybeSendDailyEmailReport(usedMillis, appDurations)

        val limitMinutes = currentDailyLimitMinutes()
        val effectiveLimitMillis =
            limitMinutes * 60_000L + preferences.getExtraTimeMinutesToday() * 60_000L
        val remainingMillis = usedMillis?.let { effectiveLimitMillis - it }
        val globalLimitReached = limitMinutes > 0 && remainingMillis != null && remainingMillis <= 0L
        val globalLimitState = getSharedPreferences(GLOBAL_LIMIT_STATE_PREFS, Context.MODE_PRIVATE)
        val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        if (globalLimitReached) {
            globalLimitState.edit().putString(KEY_GLOBAL_LIMIT_REACHED_DATE, todayKey).apply()
        } else if (remainingMillis != null) {
            globalLimitState.edit().remove(KEY_GLOBAL_LIMIT_REACHED_DATE).apply()
        }

        Log.d(
            TAG,
            "Check: owner=" + policyManager.isDeviceOwner() + ", allowed=" + allowedPackages +
                ", globalLimit=" + limitMinutes + ", globalUsed=" + (usedMillis ?: -1L) +
                ", appUsageAvailable=" + (appDurations != null)
        )

        // Compute individual app limits independently from the global screen-time cap.
        // If usage data is unavailable, keep the previous suspension state fail-safe.
        val appsOverTheirDailyLimit = appDurations?.let { durations ->
            allowedPackages.filter { packageName ->
                val appLimitMinutes = preferences.getDailyAppLimitMinutes(packageName)
                val effectiveAppLimitMinutes = appLimitMinutes +
                    preferences.getExtraAppTimeMinutesToday(packageName)
                effectiveAppLimitMinutes > 0 &&
                    (durations[packageName] ?: 0L) >= effectiveAppLimitMinutes * 60_000L
            }.toSet()
        }

        // Persist the exceeded app limits so Homey can explain why an app was closed
        // when Android returns the child to the launcher.
        if (appsOverTheirDailyLimit != null) {
            getSharedPreferences(APP_LIMIT_STATE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(APP_LIMIT_REACHED_DATE, todayKey)
                .putStringSet(APP_LIMIT_REACHED_PACKAGES, appsOverTheirDailyLimit)
                .apply()
        }
        allowedPackages.forEach { appPackage ->
            val appLimit = preferences.getDailyAppLimitMinutes(appPackage)
            val appExtra = preferences.getExtraAppTimeMinutesToday(appPackage)
            val appUsed = appDurations?.get(appPackage)
            Log.d(
                TAG,
                "App limit: package=" + appPackage + ", limitMinutes=" + appLimit +
                    ", extraMinutes=" + appExtra +
                    ", usedMillis=" + (appUsed ?: -1L) +
                    ", reached=" + (appLimit + appExtra > 0 && appUsed != null && appUsed >= (appLimit + appExtra) * 60_000L)
            )
        }

        val packagesToSuspend = when {
            globalLimitReached -> allowedPackages
            appsOverTheirDailyLimit != null -> appsOverTheirDailyLimit
            else -> null
        }
        Log.d(TAG, "Suspension target=" + (packagesToSuspend?.toString() ?: "UNCHANGED"))
        updateAllowedAppsSuspension(packagesToSuspend)

        if (limitMinutes <= 0 || remainingMillis == null) return

        val prefs = getSharedPreferences(WARNING_PREFS, Context.MODE_PRIVATE)
        val tenMinuteSent = prefs.getString(KEY_TEN_MINUTE_DATE, null) == todayKey
        val twoMinuteSent = prefs.getString(KEY_TWO_MINUTE_DATE, null) == todayKey
        val expiredSent = prefs.getString(KEY_EXPIRED_DATE, null) == todayKey

        if (remainingMillis <= 0L && !expiredSent) {
            prefs.edit()
                .putString(KEY_TEN_MINUTE_DATE, todayKey)
                .putString(KEY_TWO_MINUTE_DATE, todayKey)
                .putString(KEY_EXPIRED_DATE, todayKey)
                .apply()
            showWarning(
                EXPIRED_NOTIFICATION_ID,
                "Temps d'écran écoulé",
                "Le plafond quotidien de temps d'écran est atteint."
            )
        } else if (remainingMillis <= TWO_MINUTES_MS && !twoMinuteSent) {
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

    private fun maybeSendDailyEmailReport(
        screenMillis: Long,
        appDurations: Map<String, Long>?
    ) {
        if (!EmailReportSettings.isConfigured(this) || appDurations == null) return

        val now = Calendar.getInstance()
        if (now.get(Calendar.HOUR_OF_DAY) < REPORT_SEND_HOUR ||
            (now.get(Calendar.HOUR_OF_DAY) == REPORT_SEND_HOUR &&
                now.get(Calendar.MINUTE) < REPORT_SEND_MINUTE)
        ) return

        // Any foreground app other than Homey counts as actual phone activity.
        val hasPhoneActivity = appDurations.any { (packageName, duration) ->
            packageName != packageNameForHomey() && duration > 0L
        }
        if (!hasPhoneActivity) return

        val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now.time)
        val reportPrefs = getSharedPreferences(EMAIL_REPORT_PREFS, Context.MODE_PRIVATE)
        if (reportPrefs.getString(KEY_EMAIL_SENT_DATE, null) == todayKey) return

        val lastAttempt = reportPrefs.getLong(KEY_EMAIL_LAST_ATTEMPT, 0L)
        if (System.currentTimeMillis() - lastAttempt < EMAIL_RETRY_INTERVAL_MS) return
        if (!emailSendInFlight.compareAndSet(false, true)) return

        reportPrefs.edit().putLong(KEY_EMAIL_LAST_ATTEMPT, System.currentTimeMillis()).apply()
        emailExecutor.execute {
            try {
                val address = EmailReportSettings.getAddress(this)
                val password = EmailReportSettings.getPassword(this)
                val html = DailyEmailReport.buildHtml(this, screenMillis, appDurations)
                val subjectDate = SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE).format(now.time)
                GmailSmtpSender.send(
                    address,
                    password,
                    "Homey – rapport quotidien du $subjectDate",
                    html
                )
                reportPrefs.edit().putString(KEY_EMAIL_SENT_DATE, todayKey).apply()
            } catch (_: Exception) {
                // A failed/offline attempt is retried automatically after the retry interval.
            } finally {
                emailSendInFlight.set(false)
            }
        }
    }

    private fun packageNameForHomey(): String = packageName

    private fun updateAllowedAppsSuspension(packagesToSuspend: Set<String>?) {
        if (!policyManager.isDeviceOwner()) {
            Log.e(TAG, "Cannot suspend apps: Homey is not device owner.")
            return
        }
        val failures = policyManager.updateAllowedAppsSuspension(
            preferences.getAllowedPackages(),
            packagesToSuspend
        )
        if (failures.isNotEmpty()) {
            Log.e(TAG, "Android failed to change suspension state for: " + failures)
        } else {
            Log.d(TAG, "Android suspension update completed without reported failures.")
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

    private fun hasUsageStatsAccess(): Boolean =
        ScreenTimeUsage.hasUsageStatsAccess(this)

    private fun getScreenUsableDurationToday(): Long? =
        ScreenTimeUsage.getScreenUsableDurationToday(this)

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

    companion object {
        fun resetWarningState(context: Context) {
            context.getSharedPreferences(WARNING_PREFS, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        }

        private const val TAG = "HomeyScreenTime"
        private const val GLOBAL_LIMIT_STATE_PREFS = "screen_time_global_limit_state"
        private const val KEY_GLOBAL_LIMIT_REACHED_DATE = "global_limit_reached_date"
        const val APP_LIMIT_STATE_PREFS = "screen_time_app_limit_state"
        const val APP_LIMIT_REACHED_DATE = "app_limit_reached_date"
        const val APP_LIMIT_REACHED_PACKAGES = "app_limit_reached_packages"
        private const val TRACKING_CHANNEL_ID = "screen_time_tracking"
        const val WARNING_CHANNEL_ID = "screen_time_warnings"
        const val TRACKING_NOTIFICATION_ID = 4100
        const val TEN_MINUTE_NOTIFICATION_ID = 4101
        const val TWO_MINUTE_NOTIFICATION_ID = 4102
        const val EXPIRED_NOTIFICATION_ID = 4103
        const val CHECK_INTERVAL_MS = 10_000L
        const val VOLUME_CHECK_INTERVAL_MS = 1_000L
        const val TEN_MINUTES_MS = 10 * 60_000L
        const val TWO_MINUTES_MS = 2 * 60_000L
        const val WARNING_PREFS = "screen_time_warning_state"
        const val KEY_TEN_MINUTE_DATE = "ten_minute_warning_date"
        const val KEY_TWO_MINUTE_DATE = "two_minute_warning_date"
        const val KEY_EXPIRED_DATE = "expired_warning_date"
        const val EMAIL_REPORT_PREFS = "homey_daily_email_report_state"
        const val KEY_EMAIL_SENT_DATE = "email_sent_date"
        const val KEY_EMAIL_LAST_ATTEMPT = "email_last_attempt"
        const val REPORT_SEND_HOUR = 20
        const val REPORT_SEND_MINUTE = 30
        const val EMAIL_RETRY_INTERVAL_MS = 15 * 60_000L
    }
}
