package com.homecage.kiosk

import android.app.Activity
import android.app.AlertDialog
import android.app.usage.UsageStatsManager
import android.app.usage.UsageEvents
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.BatteryManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.homecage.kiosk.admin.KioskPolicyManager
import com.homecage.kiosk.data.AppRepository
import com.homecage.kiosk.data.KioskPreferences
import com.homecage.kiosk.data.LaunchableApp
import com.homecage.kiosk.locale.AppLocaleManager
import com.homecage.kiosk.protection.KioskAccessibilityService
import com.homecage.kiosk.ui.HomeCageColors
import com.homecage.kiosk.time.ScreenTimeWarningService
import com.homecage.kiosk.time.ScreenTimeUsage
import com.homecage.kiosk.time.ScreenTimeHistory
import com.homecage.kiosk.time.EmailReportSettings
import com.homecage.kiosk.time.GmailSmtpSender
import com.homecage.kiosk.time.DailyEmailReport
import com.homecage.kiosk.time.ExtraTimeHistory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var preferences: KioskPreferences
    private lateinit var appRepository: AppRepository
    private lateinit var policyManager: KioskPolicyManager
    private var launchableApps: List<LaunchableApp> = emptyList()
    private var currentScreen = Screen.LAUNCHER
    private var pinWorkInFlight = false
    private val clockHandler = Handler(Looper.getMainLooper())
    private var clockView: TextView? = null
    private var batteryView: TextView? = null
    private val clockTick = object : Runnable {
        override fun run() {
            clockView?.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            updateBatteryIndicator()
            clockHandler.postDelayed(this, 1000)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferences = KioskPreferences(this)
        appRepository = AppRepository(this)
        policyManager = KioskPolicyManager(this)
        refreshApps()
        applyCurrentPolicies()
        showLauncherScreen()
    }

    override fun onResume() {
        super.onResume()
        if (clockView != null) {
            clockHandler.removeCallbacks(clockTick)
            clockHandler.post(clockTick)
        }
        enterImmersiveMode()
        if (::policyManager.isInitialized) {
            refreshApps()
            applyCurrentPolicies()
            if (!preferences.isAdminSessionUnlocked()) {
                policyManager.startLockTaskIfReady(this)
            }
            ensureScreenTimeWarningMonitoring()
            // Deezer and other allowed apps run outside Homey. Rebuild the launcher
            // when the user returns so the global time-limit card reflects current usage.
            if (currentScreen == Screen.LAUNCHER) {
                clockHandler.postDelayed({
                    if (!isFinishing && currentScreen == Screen.LAUNCHER) {
                        showLauncherScreen()
                    }
                }, 750L)
            }
        }
    }

    override fun onStop() {
        clockHandler.removeCallbacks(clockTick)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (currentScreen == Screen.ADMIN) {
            showLauncherScreen()
        }
    }

    private fun showLauncherScreen() {
        currentScreen = Screen.LAUNCHER
        preferences.clearAdminSession()
        refreshApps()

        val root = homeRoot()
        root.addView(kioskHeader(onAdminClick = { showAdminPinDialog() }))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(12), dp(18), dp(24))
        }

        content.addView(TextView(this).apply {
            text = getString(R.string.home_player_welcome)
            textSize = 25f
            setTextColor(HomeCageColors.TextPrimary)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }, matchWrapParams(bottom = 4))
        content.addView(TextView(this).apply {
            text = getString(R.string.home_player_hint)
            textSize = 14f
            setTextColor(HomeCageColors.TextSecondary)
            gravity = Gravity.CENTER
        }, matchWrapParams(bottom = 22))

        val firstRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        firstRow.addView(playerTile("♫", getString(R.string.home_tile_music), getString(R.string.home_tile_music_hint), HomeCageColors.TileMint) {
            launchPlayerMusic()
        }, LinearLayout.LayoutParams(0, dp(164), 1f).apply { marginEnd = dp(7) })
        firstRow.addView(playerTile("▧", getString(R.string.home_tile_photos), getString(R.string.home_tile_photos_hint), HomeCageColors.TileLavender) {
            launchPlayerPhotos()
        }, LinearLayout.LayoutParams(0, dp(164), 1f).apply { marginStart = dp(7) })
        content.addView(firstRow, matchWrapParams(bottom = 14))

        val secondRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        secondRow.addView(playerTile("⌁", getString(R.string.home_tile_devices), getString(R.string.home_tile_devices_hint), HomeCageColors.TilePeach) {
            openSystemPanel(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_BLUETOOTH_SETTINGS)
        }, LinearLayout.LayoutParams(0, dp(164), 1f).apply { marginEnd = dp(7) })
        secondRow.addView(playerTile("⌘", getString(R.string.home_tile_connection), getString(R.string.home_tile_connection_hint), HomeCageColors.TileSky) {
            openSystemPanel(Settings.Panel.ACTION_WIFI, Settings.ACTION_WIFI_SETTINGS)
        }, LinearLayout.LayoutParams(0, dp(164), 1f).apply { marginStart = dp(7) })
        content.addView(secondRow, matchWrapParams(bottom = 14))

        val thirdRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        thirdRow.addView(
            playerTile(
                "◎",
                getString(R.string.home_tile_internet),
                getString(R.string.home_tile_internet_hint),
                HomeCageColors.TileButter,
                compact = true
            ) {
                startActivity(Intent(this, com.homecage.kiosk.web.InternetBrowserActivity::class.java))
            },
            LinearLayout.LayoutParams(0, dp(108), 1f).apply {
                marginStart = dp(7)
                marginEnd = dp(7)
            }
        )
        content.addView(thirdRow)
        if (isDailyScreenLimitReached()) {
            content.addView(screenTimeExceededCard(), matchWrapParams(top = 14))
        }

        val appsOverDailyLimit = getAppsOverDailyLimit()
        if (appsOverDailyLimit.isNotEmpty()) {
            content.addView(
                appTimeLimitExceededCard(appsOverDailyLimit),
                matchWrapParams(top = 14)
            )
        }

        val launcherScroll = ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        launcherScroll.addView(content)
        root.addView(launcherScroll, weightParams())
        setContentView(root)
        enterImmersiveMode()
        applyCurrentPolicies()
        policyManager.startLockTaskIfReady(this)
    }

    private fun screenTimeExceededCard(): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBackground(
                HomeCageColors.CardRaised,
                HomeCageColors.WarningRed,
                radiusDp = 20,
                strokeDp = 2
            )
            setPadding(dp(18), dp(16), dp(18), dp(16))

            addView(TextView(this@MainActivity).apply {
                text = "Temps d'écran quotidien dépassé"
                textSize = 20f
                setTextColor(HomeCageColors.WarningRed)
                typeface = Typeface.DEFAULT_BOLD
            }, matchWrapParams(bottom = 8))

            addView(TextView(this@MainActivity).apply {
                text = "Le temps autorisé pour aujourd'hui est écoulé. Les applications sont temporairement verrouillées. Un parent peut accorder du temps supplémentaire avec son PIN."
                textSize = 14f
                setTextColor(HomeCageColors.TextPrimary)
                setLineSpacing(dp(2).toFloat(), 1.0f)
            }, matchWrapParams(bottom = 12))

            addView(adminActionButton("Demander du temps supplémentaire") {
                showExtraTimeDurationDialog()
            }, matchWrapParams())
        }

    private fun getAppsOverDailyLimit(): List<String> {
        val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val state = getSharedPreferences(
            ScreenTimeWarningService.APP_LIMIT_STATE_PREFS,
            Context.MODE_PRIVATE
        )
        if (state.getString(ScreenTimeWarningService.APP_LIMIT_REACHED_DATE, null) != todayKey) {
            return emptyList()
        }
        return state.getStringSet(
            ScreenTimeWarningService.APP_LIMIT_REACHED_PACKAGES,
            emptySet()
        ).orEmpty().toList()
    }

    private fun appTimeLimitExceededCard(packageNames: List<String>): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBackground(
                HomeCageColors.CardRaised,
                HomeCageColors.WarningRed,
                radiusDp = 20,
                strokeDp = 2
            )
            setPadding(dp(18), dp(16), dp(18), dp(16))

            addView(TextView(this@MainActivity).apply {
                text = "Temps autorisé atteint"
                textSize = 20f
                setTextColor(HomeCageColors.WarningRed)
                typeface = Typeface.DEFAULT_BOLD
            }, matchWrapParams(bottom = 8))

            val appNames = packageNames.map { packageName ->
                runCatching {
                    val appInfo = packageManager.getApplicationInfo(packageName, 0)
                    packageManager.getApplicationLabel(appInfo).toString()
                }.getOrDefault(packageName)
            }
            addView(TextView(this@MainActivity).apply {
                text = if (appNames.size == 1) {
                    "La limite quotidienne de ${appNames.first()} est atteinte. Cette application a été verrouillée jusqu'à demain."
                } else {
                    "Les limites quotidiennes de ${appNames.joinToString(", ")} sont atteintes. Ces applications ont été verrouillées jusqu'à demain."
                }
                textSize = 14f
                setTextColor(HomeCageColors.TextPrimary)
                setLineSpacing(dp(2).toFloat(), 1.0f)
            }, matchWrapParams(bottom = 10))

            packageNames.forEach { packageName ->
                val appName = runCatching {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
                }.getOrDefault(packageName)
                addView(adminActionButton("Ajouter du temps pour $appName") {
                    showAppExtraTimeDurationDialog(packageName, appName)
                }, matchWrapParams(top = 4))
            }
        }

    private fun showAppExtraTimeDurationDialog(packageName: String, appName: String) {
        if (!policyManager.isDeviceOwner()) {
            Toast.makeText(this, "Le blocage effectif nécessite le mode Device Owner.", Toast.LENGTH_LONG).show()
            return
        }
        val choices = arrayOf("15 minutes", "30 minutes", "45 minutes", "60 minutes", "Autre durée…")
        AlertDialog.Builder(this)
            .setTitle("Temps supplémentaire · $appName")
            .setItems(choices) { _, which ->
                if (which == choices.lastIndex) {
                    val durationInput = EditText(this).apply {
                        hint = "Durée en minutes (1 à 120)"
                        inputType = InputType.TYPE_CLASS_NUMBER
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Durée personnalisée")
                        .setView(durationInput)
                        .setNegativeButton("Annuler", null)
                        .setPositiveButton("Continuer") { _, _ ->
                            val minutes = durationInput.text.toString().toIntOrNull()
                            if (minutes == null || minutes !in 1..120) {
                                Toast.makeText(this, "Saisis une durée entre 1 et 120 minutes.", Toast.LENGTH_LONG).show()
                            } else confirmAppExtraTimeWithPin(packageName, appName, minutes)
                        }
                        .show()
                } else {
                    confirmAppExtraTimeWithPin(packageName, appName, listOf(15, 30, 45, 60)[which])
                }
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun confirmAppExtraTimeWithPin(packageName: String, appName: String, minutes: Int) {
        val pinField = pinInput("PIN parental")
        val dialog = AlertDialog.Builder(this)
            .setTitle("Validation parentale")
            .setMessage("Saisis le PIN parental pour accorder $minutes minutes supplémentaires à $appName.")
            .setView(pinField)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Valider") { _, _ ->
                val pin = pinField.text.toString()
                Thread {
                    val valid = runCatching { preferences.verifyPin(pin) }.getOrDefault(false)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (!valid) {
                            Toast.makeText(this, "PIN incorrect.", Toast.LENGTH_LONG).show()
                            return@runOnUiThread
                        }
                        val granted = runCatching {
                            preferences.grantExtraAppTimeMinutes(packageName, minutes)
                        }.getOrDefault(0)
                        if (granted <= 0) {
                            Toast.makeText(this, "Le plafond de temps supplémentaire pour cette application est atteint.", Toast.LENGTH_LONG).show()
                            return@runOnUiThread
                        }
                        val state = getSharedPreferences(
                            ScreenTimeWarningService.APP_LIMIT_STATE_PREFS,
                            Context.MODE_PRIVATE
                        )
                        val remainingPackages = state.getStringSet(
                            ScreenTimeWarningService.APP_LIMIT_REACHED_PACKAGES,
                            emptySet()
                        ).orEmpty().toMutableSet().apply { remove(packageName) }
                        state.edit()
                            .putStringSet(ScreenTimeWarningService.APP_LIMIT_REACHED_PACKAGES, remainingPackages)
                            .apply()

                        ensureScreenTimeWarningMonitoring()
                        val serviceIntent = Intent(this, ScreenTimeWarningService::class.java)
                        runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
                            else startService(serviceIntent)
                        }
                        Toast.makeText(this, "$granted minutes supplémentaires accordées à $appName.", Toast.LENGTH_LONG).show()
                        clockHandler.postDelayed({
                            if (!isFinishing && currentScreen == Screen.LAUNCHER) showLauncherScreen()
                        }, 1_000L)
                    }
                }.start()
            }
            .create()
        dialog.show()
        pinField.transformationMethod = PasswordTransformationMethod.getInstance()
    }

    private fun playerTile(
        symbol: String,
        title: String,
        subtitle: String,
        tileColor: Int,
        compact: Boolean = false,
        onClick: () -> Unit
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        background = roundedBackground(tileColor, HomeCageColors.Border, radiusDp = 24)
        setPadding(dp(10), dp(if (compact) 0 else 14), dp(10), dp(if (compact) 4 else 12))
        contentDescription = "$title. $subtitle"
        setOnClickListener { onClick() }

        addView(TextView(this@MainActivity).apply {
            text = symbol
            textSize = if (compact) 30f else 42f
            gravity = Gravity.CENTER
            setTextColor(HomeCageColors.AccentGreen)
            typeface = Typeface.DEFAULT_BOLD
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, matchWrapParams(bottom = if (compact) 2 else 8))
        addView(TextView(this@MainActivity).apply {
            text = title
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(HomeCageColors.TextPrimary)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        }, matchWrapParams(bottom = if (compact) 1 else 4))
        addView(TextView(this@MainActivity).apply {
            text = subtitle
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(HomeCageColors.TextSecondary)
            maxLines = 2
        })
    }

    private fun launchPlayerMusic() {
        val deezer = launchableApps.firstOrNull {
            it.packageName == "deezer.android.app" ||
                it.packageName == "com.deezer.android.app" ||
                it.label.contains("Deezer", ignoreCase = true)
        }
        if (deezer == null) {
            Toast.makeText(this, R.string.home_deezer_not_installed, Toast.LENGTH_LONG).show()
            return
        }
        launchAllowedPlayerApp(deezer)
    }

    private fun launchPlayerPhotos() {
        val photosApp = launchableApps.firstOrNull { app ->
            app.packageName in preferences.getAllowedPackages() &&
                (app.label.contains("gallery", ignoreCase = true) ||
                    app.label.contains("photo", ignoreCase = true) ||
                    app.packageName.contains("gallery", ignoreCase = true) ||
                    app.packageName.contains("photos", ignoreCase = true))
        }
        if (photosApp == null) {
            Toast.makeText(this, R.string.home_photos_not_configured, Toast.LENGTH_LONG).show()
            return
        }
        launchAllowedPlayerApp(photosApp)
    }

    private fun launchAllowedPlayerApp(app: LaunchableApp) {
        if (app.packageName !in preferences.getAllowedPackages()) {
            Toast.makeText(this, R.string.home_app_not_allowed, Toast.LENGTH_LONG).show()
            return
        }
        val intent = packageManager.getLaunchIntentForPackage(app.packageName)
        if (intent == null) {
            Toast.makeText(this, getString(R.string.toast_open_failed, app.label), Toast.LENGTH_SHORT).show()
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
            .onFailure {
                Toast.makeText(this, R.string.toast_launch_blocked, Toast.LENGTH_SHORT).show()
            }
    }

    private fun openSystemPanel(panelAction: String, fallbackAction: String) {
        val panelIntent = Intent(panelAction)
        val fallbackIntent = Intent(fallbackAction)
        val opened = runCatching { startActivity(panelIntent) }.isSuccess
        if (!opened) {
            runCatching { startActivity(fallbackIntent) }
                .onFailure {
                    Toast.makeText(this, R.string.toast_open_settings_failed, Toast.LENGTH_LONG).show()
                }
        }
    }

    private fun showAdminPinDialog() {
        val input = pinInput(getString(R.string.pin_label))
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.admin_pin_title)
            .setView(paddedDialogView(input))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_open, null)
            .create()

        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnShowListener {
            val openButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            openButton.isEnabled = false
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    openButton.isEnabled = (s?.length ?: 0) in 4..12
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
            openButton.setOnClickListener {
                val pin = input.text.toString()
                openButton.isEnabled = false
                input.isEnabled = false
                verifyAdminPinInBackground(pin) { isValid, errorMessage ->
                    if (!dialog.isShowing) return@verifyAdminPinInBackground
                    input.isEnabled = true
                    openButton.isEnabled = input.text.length in 4..12
                    when {
                        errorMessage != null ->
                            Toast.makeText(this, errorMessage, Toast.LENGTH_LONG).show()
                        isValid -> {
                            dialog.dismiss()
                            showAdminScreen()
                        }
                        else -> input.error = getString(R.string.error_wrong_pin)
                    }
                }
            }
            enterImmersiveMode()
            policyManager.startLockTaskIfReady(this)
        }
        dialog.setOnDismissListener {
            enterImmersiveMode()
            policyManager.startLockTaskIfReady(this)
        }
        dialog.show()
        // Match the working Internet PIN flow: reapply after the dialog attaches the field.
        input.transformationMethod = PasswordTransformationMethod.getInstance()
    }

    private fun showAdminScreen() {
        currentScreen = Screen.ADMIN
        preferences.markAdminSessionUnlocked()
        refreshApps()

        val selectedPackages = preferences.getAllowedPackages().toMutableSet()
        val selectedWebDomains = preferences.getAllowedWebDomains().toMutableSet()
        val root = verticalRoot()
        root.addView(
            adminHeader(
                onBack = { showLauncherScreen() },
                onSave = {
                    preferences.setAllowedPackages(selectedPackages)
                    preferences.setAllowedWebDomains(selectedWebDomains)
                    applyCurrentPolicies()
                    Toast.makeText(this, R.string.toast_allowed_list_saved, Toast.LENGTH_SHORT).show()
                    showLauncherScreen()
                }
            )
        )

        val scrollView = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        scrollView.addView(content)
        root.addView(scrollView, weightParams())
        content.addView(kioskControlSection())
        content.addView(parentalDashboardSection(selectedPackages))
        content.addView(dailyEmailReportSettingsSection())
        content.addView(headphoneVolumeLimitSection())
        content.addView(policyStatusSection())
        content.addView(languageSection())
        content.addView(fallbackProtectionSection())
        content.addView(pinSection())
        content.addView(
            collapsibleAdminSection(
                "Diagnostics du temps d'écran et de Deezer",
                timeTrackingDiagnosticSection()
            )
        )
        content.addView(screenTimeRulesSection())
        content.addView(
            collapsibleAdminSection(
                "Historique du temps d'écran",
                screenTimeHistorySection()
            )
        )
        content.addView(appTimeLimitsSection(selectedPackages))
        content.addView(internetWhitelistSection(selectedWebDomains))
        content.addView(sectionTitle(getString(R.string.section_allowed_apps)))

        if (launchableApps.isEmpty()) {
            content.addView(infoText(getString(R.string.empty_no_launchable_apps)))
        } else {
            launchableApps.forEach { app ->
                content.addView(appCheckRow(app, selectedPackages))
            }
        }

        content.addView(adminActionButton(getString(R.string.button_disable_protection_remove)) {
            confirmRemoval()
        })

        setContentView(root)
        enterImmersiveMode()
    }


    private fun kioskControlSection(): View {
        val paused = policyManager.isKioskPaused()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoText(
                if (paused) {
                    "Le mode kiosque est en pause. Android et les paramètres sont accessibles."
                } else {
                    "Désactive temporairement le verrouillage pour accéder à Android et aux paramètres du téléphone. Les réglages Homey sont conservés."
                }
            ))
            addView(adminActionButton(
                if (paused) "Réactiver le mode kiosque" else "Quitter le mode kiosque"
            ) {
                if (policyManager.isKioskPaused()) {
                    policyManager.resumeKioskForAdmin(
                        this@MainActivity,
                        preferences.getAllowedPackages(),
                        preferences.isLockdownEnabled()
                    )
                    Toast.makeText(this@MainActivity, "Mode kiosque réactivé.", Toast.LENGTH_LONG).show()
                } else {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Quitter le mode kiosque ?")
                        .setMessage("Les protections de verrouillage seront suspendues. Tu pourras accéder à Android, puis revenir dans Homey et réactiver le kiosque depuis l'Admin.")
                        .setNegativeButton("Annuler", null)
                        .setPositiveButton("Continuer") { _, _ ->
                            policyManager.pauseKioskForAdmin(this@MainActivity)
                            Toast.makeText(this@MainActivity, "Mode kiosque en pause. Tu peux maintenant revenir à l'accueil Android.", Toast.LENGTH_LONG).show()
                            showAdminScreen()
                        }
                        .show()
                }
            }, matchWrapParams(top = 8))
        }
        return section("Accès à Android", body)
    }

    private fun confirmRemoval() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_disable_protection_title)
            .setMessage(
                getString(R.string.dialog_disable_protection_message)
            )
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_disable) { _, _ ->
                if (policyManager.clearDeviceOwnerForRemoval(this)) {
                    Toast.makeText(this, R.string.toast_protection_disabled, Toast.LENGTH_LONG).show()
                    openOwnAppSettings()
                }
            }
            .show()
    }

    private fun openOwnAppSettings(showErrorToast: Boolean = false) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }
            .onFailure {
                if (showErrorToast) {
                    Toast.makeText(this, R.string.toast_open_settings_failed, Toast.LENGTH_LONG).show()
                }
            }
    }

    private fun openAccessibilityServiceSettings() {
        val serviceComponent = ComponentName(this, KioskAccessibilityService::class.java)
        val detailIntent = Intent(ACTION_ACCESSIBILITY_DETAILS_SETTINGS).apply {
            putExtra(Intent.EXTRA_COMPONENT_NAME, serviceComponent)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartSettingsActivity(detailIntent)) return

        val listIntent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!tryStartSettingsActivity(listIntent)) {
            Toast.makeText(this, R.string.toast_open_settings_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun tryStartSettingsActivity(intent: Intent): Boolean =
        runCatching {
            startActivity(intent)
        }.isSuccess

    private fun isDailyScreenLimitReached(): Boolean {
        val today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        val limit = if (today == Calendar.SATURDAY || today == Calendar.SUNDAY) {
            preferences.getWeekendScreenLimitMinutes()
        } else {
            preferences.getWeekdayScreenLimitMinutes()
        }
        if (limit <= 0) {
            clearGlobalLimitReachedState()
            return false
        }
        val used = ScreenTimeUsage.getScreenUsableDurationToday(this)
        val effectiveLimit = (limit + preferences.getExtraTimeMinutesToday()) * 60_000L
        val computedReached = used != null && used >= effectiveLimit
        return computedReached || isGlobalLimitReachedStoredToday()
    }

    private fun isGlobalLimitReachedStoredToday(): Boolean {
        val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return getSharedPreferences(GLOBAL_LIMIT_STATE_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_GLOBAL_LIMIT_REACHED_DATE, null) == todayKey
    }

    private fun clearGlobalLimitReachedState() {
        getSharedPreferences(GLOBAL_LIMIT_STATE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_GLOBAL_LIMIT_REACHED_DATE)
            .apply()
    }

    private fun showExtraTimeDurationDialog() {
        if (!policyManager.isDeviceOwner()) {
            Toast.makeText(this, "Le blocage effectif nécessite d'abord l'activation du mode Device Owner.", Toast.LENGTH_LONG).show()
            return
        }
        val choices = arrayOf("15 minutes", "30 minutes", "45 minutes", "60 minutes", "Autre durée…")
        AlertDialog.Builder(this)
            .setTitle("Demander du temps supplémentaire")
            .setItems(choices) { _, which ->
                if (which == choices.lastIndex) {
                    val durationInput = EditText(this).apply {
                        hint = "Durée en minutes (1 à 120)"
                        inputType = InputType.TYPE_CLASS_NUMBER
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Durée personnalisée")
                        .setView(durationInput)
                        .setNegativeButton("Annuler", null)
                        .setPositiveButton("Continuer") { _, _ ->
                            val minutes = durationInput.text.toString().toIntOrNull()
                            if (minutes == null || minutes !in 1..120) {
                                Toast.makeText(this, "Saisis une durée entre 1 et 120 minutes.", Toast.LENGTH_LONG).show()
                            } else confirmExtraTimeWithPin(minutes)
                        }
                        .show()
                } else confirmExtraTimeWithPin(listOf(15, 30, 45, 60)[which])
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun confirmExtraTimeWithPin(minutes: Int) {
        val pinField = pinInput("PIN parental")
        val dialog = AlertDialog.Builder(this)
            .setTitle("Validation parentale")
            .setMessage("Saisis le PIN parental pour accorder $minutes minutes supplémentaires.")
            .setView(pinField)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Valider") { _, _ ->
                val pin = pinField.text.toString()
                Thread {
                    val valid = runCatching { preferences.verifyPin(pin) }.getOrDefault(false)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (!valid) {
                            Toast.makeText(this, "PIN incorrect.", Toast.LENGTH_LONG).show()
                            return@runOnUiThread
                        }
                        val granted = runCatching { preferences.grantExtraTimeMinutes(minutes) }.getOrDefault(0)
                        if (granted <= 0) {
                            Toast.makeText(this, "Le plafond de temps supplémentaire quotidien est atteint.", Toast.LENGTH_LONG).show()
                            return@runOnUiThread
                        }
                        ExtraTimeHistory.recordGrant(this, granted)
                        clearGlobalLimitReachedState()
                        // The background monitor recalculates both global and per-app limits.
                        Toast.makeText(this, "$granted minutes supplémentaires accordées.", Toast.LENGTH_LONG).show()
                        showLauncherScreen()
                    }
                }.start()
            }
            .create()
        dialog.show()
        // Same post-attachment masking used by the already-working Internet PIN dialog.
        pinField.transformationMethod = PasswordTransformationMethod.getInstance()
    }

    private fun launchApp(app: LaunchableApp) {
        if (preferences.isLockdownEnabled()) {
            Toast.makeText(this, R.string.toast_lockdown_active, Toast.LENGTH_LONG).show()
            return
        }

        val intent = packageManager.getLaunchIntentForPackage(app.packageName)
        if (intent == null) {
            Toast.makeText(this, getString(R.string.toast_open_failed, app.label), Toast.LENGTH_SHORT).show()
            return
        }

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {
            startActivity(intent)
        }.onFailure {
            Toast.makeText(this, R.string.toast_launch_blocked, Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyCurrentPolicies() {
        policyManager.applyDeviceOwnerPolicies(
            allowedPackages = preferences.getAllowedPackages(),
            lockdownEnabled = preferences.isLockdownEnabled()
        )
    }

    private fun refreshApps() {
        launchableApps = appRepository.getLaunchableApps()
    }

    private fun policyStatusSection(): View {
        val status = if (policyManager.isDeviceOwner()) {
            getString(R.string.policy_device_owner_active)
        } else {
            getString(
                R.string.policy_device_owner_inactive,
                policyManager.setupCommand(),
                policyManager.setHomeCommand()
            )
        }

        val text = infoText(status).apply {
            setTextIsSelectable(true)
        }
        return section(getString(R.string.section_protection_status), text)
    }

    private fun fallbackProtectionSection(): View {
        val deviceAdminStatus = if (policyManager.isDeviceAdminActive()) getString(R.string.status_enabled) else getString(R.string.status_disabled)
        val accessibilityStatus = if (isAccessibilityProtectionEnabled()) getString(R.string.status_enabled) else getString(R.string.status_disabled)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoText(getString(R.string.fallback_status, deviceAdminStatus, accessibilityStatus)))
            addView(adminActionButton(getString(R.string.button_enable_device_admin)) {
                preferences.markAdminSessionUnlocked()
                runCatching { startActivity(policyManager.deviceAdminActivationIntent()) }
            }, matchWrapParams(top = 8))
            addView(adminActionButton(getString(R.string.button_open_accessibility_service)) {
                preferences.markAdminSessionUnlocked()
                openAccessibilityServiceSettings()
            }, matchWrapParams(top = 8))
            addView(infoText(getString(R.string.restricted_settings_help)), matchWrapParams(top = 10))
            addView(adminActionButton(getString(R.string.button_open_restricted_settings)) {
                preferences.markAdminSessionUnlocked()
                openOwnAppSettings(showErrorToast = true)
            }, matchWrapParams(top = 8))
        }
        return section(getString(R.string.section_fallback_protection), container)
    }

    private fun isAccessibilityProtectionEnabled(): Boolean {
        val enabledServices = Settings.Secure.getString(
            contentResolver,            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val expected = ComponentName(this, KioskAccessibilityService::class.java)
        return enabledServices.split(':').any { rawComponent ->
            val component = ComponentName.unflattenFromString(rawComponent)
            component?.packageName == expected.packageName &&
                component.className == expected.className
        }
    }


    private fun ensureScreenTimeWarningMonitoring() {
        val day = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        val limit = if (day == Calendar.SATURDAY || day == Calendar.SUNDAY) {
            preferences.getWeekendScreenLimitMinutes()
        } else {
            preferences.getWeekdayScreenLimitMinutes()
        }
        val serviceIntent = Intent(this, ScreenTimeWarningService::class.java)

        val hasAppLimits = preferences.getAllowedPackages().any { packageName ->
            preferences.getDailyAppLimitMinutes(packageName) > 0
        }
        if (limit <= 0 && !hasAppLimits && !EmailReportSettings.isConfigured(this)) {
            stopService(serviceIntent)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            val permissionPrefs = getSharedPreferences("homey_notification_permission", MODE_PRIVATE)
            if (!permissionPrefs.getBoolean("requested", false)) {
                permissionPrefs.edit().putBoolean("requested", true).apply()
                requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_NOTIFICATION_PERMISSION
                )
            }
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        }.onFailure {
            Toast.makeText(
                this,
                "Le suivi en arrière-plan n'a pas pu démarrer.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun parentalDashboardSection(selectedPackages: Set<String>): View {
        val reportContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun reportText(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) typeface = Typeface.DEFAULT_BOLD
            }

        fun addUsageBar(parent: LinearLayout, fraction: Float, color: Int) {
            val progress = fraction.coerceIn(0f, 1f)
            val track = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = roundedBackground(
                    HomeCageColors.Border,
                    HomeCageColors.Border,
                    radiusDp = 8
                )
                clipToOutline = true
            }
            track.addView(
                View(this).apply {
                    background = roundedBackground(color, color, radiusDp = 8)
                },
                LinearLayout.LayoutParams(0, dp(8), progress)
            )
            track.addView(
                View(this),
                LinearLayout.LayoutParams(0, dp(8), 1f - progress)
            )
            parent.addView(track, matchWrapParams(top = 7))
        }

        fun refreshDashboard() {
            reportContent.removeAllViews()
            val usedMillis = getScreenUsableDurationToday()
            if (usedMillis == null) {
                reportContent.addView(infoText(
                    "Temps d'écran indisponible. Vérifie l'autorisation d'accès aux statistiques d'utilisation."
                ))
                return
            }

            val today = Calendar.getInstance()
            val dayOfWeek = today.get(Calendar.DAY_OF_WEEK)
            val isWeekend = dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY
            val limitMinutes = if (isWeekend) {
                preferences.getWeekendScreenLimitMinutes()
            } else {
                preferences.getWeekdayScreenLimitMinutes()
            }
            val extraMinutes = preferences.getExtraTimeMinutesToday()
            val effectiveLimitMinutes = limitMinutes + extraMinutes
            val limitMillis = effectiveLimitMinutes * 60_000L
            val remainingMillis = (limitMillis - usedMillis).coerceAtLeast(0L)
            val globalFraction = if (limitMillis > 0L) {
                (usedMillis.toFloat() / limitMillis).coerceIn(0f, 1f)
            } else 0f

            val dateLabel = SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(today.time)
            val globalCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = roundedBackground(
                    HomeCageColors.TileSky,
                    HomeCageColors.Border,
                    radiusDp = 20
                )
                addView(reportText("AUJOURD'HUI · ${dateLabel}", 12f, HomeCageColors.TextSecondary, true))
                addView(reportText(formatDuration(usedMillis), 32f, HomeCageColors.TextPrimary, true),
                    matchWrapParams(top = 5))
                addView(reportText("Temps d'écran utilisé", 13f, HomeCageColors.TextSecondary),
                    matchWrapParams(top = 1))
                if (limitMinutes > 0) {
                    addUsageBar(this, globalFraction, HomeCageColors.AccentGreen)
                    val remainingText = if (remainingMillis > 0L) {
                        "Encore ${formatDuration(remainingMillis)} sur un plafond de ${effectiveLimitMinutes} min"
                    } else {
                        "Plafond quotidien atteint"
                    }
                    addView(reportText(remainingText, 14f, HomeCageColors.TextPrimary, true),
                        matchWrapParams(top = 9))
                } else {
                    addView(reportText("Aucun plafond global défini", 14f, HomeCageColors.TextSecondary),
                        matchWrapParams(top = 8))
                }
            }
            reportContent.addView(globalCard, matchWrapParams(bottom = 12))

            reportContent.addView(reportText("Applications utilisées", 18f, HomeCageColors.TextPrimary, true),
                matchWrapParams(bottom = 7))

            val appDurations = getAppForegroundDurationsToday()
            if (appDurations == null) {
                reportContent.addView(infoText("Temps par application indisponible."))
            } else {
                val topApps = appDurations.entries
                    .filter { it.key in selectedPackages && it.value > 0L }
                    .sortedByDescending { it.value }
                    .take(5)

                if (topApps.isEmpty()) {
                    reportContent.addView(infoText("Aucune utilisation d'application autorisée enregistrée aujourd'hui."))
                } else {
                    topApps.forEach { (packageName, duration) ->
                        val app = launchableApps.firstOrNull { it.packageName == packageName }
                        val label = app?.label ?: packageName
                        val appLimit = preferences.getDailyAppLimitMinutes(packageName)
                        val appLimitMillis = appLimit * 60_000L
                        val appRemaining = (appLimitMillis - duration).coerceAtLeast(0L)
                        val appFraction = if (appLimitMillis > 0L) {
                            (duration.toFloat() / appLimitMillis).coerceIn(0f, 1f)
                        } else 0f
                        val reachedLimit = appLimit > 0 && duration >= appLimitMillis

                        val appCard = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            background = roundedBackground(
                                HomeCageColors.Card,
                                HomeCageColors.Border,
                                radiusDp = 16
                            )
                            addView(reportText(label, 15f, HomeCageColors.TextPrimary, true))
                            addView(reportText(formatDuration(duration), 19f, HomeCageColors.TextPrimary, true),
                                matchWrapParams(top = 3))
                            if (appLimit > 0) {
                                addUsageBar(
                                    this,
                                    appFraction,
                                    if (reachedLimit) HomeCageColors.WarningRed else HomeCageColors.AccentGreen
                                )
                                val limitLabel = if (reachedLimit) {
                                    "Plafond atteint · ${appLimit} min"
                                } else {
                                    "Encore ${formatDuration(appRemaining)} · plafond ${appLimit} min"
                                }
                                addView(reportText(limitLabel, 12f, HomeCageColors.TextSecondary),
                                    matchWrapParams(top = 6))
                            } else {
                                addView(reportText("Aucun plafond défini", 12f, HomeCageColors.TextSecondary),
                                    matchWrapParams(top = 4))
                            }
                        }
                        reportContent.addView(appCard, matchWrapParams(bottom = 8))
                    }
                }
            }

            reportContent.addView(infoText(
                "Les plafonds déclenchent actuellement des avertissements, mais ne bloquent pas encore les applications. " +
                    "Le temps d'écoute Deezer lorsque l'écran est éteint n'est pas inclus."
            ), matchWrapParams(top = 8))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(reportContent)
            addView(adminActionButton("Actualiser le rapport") {
                refreshDashboard()
            }, matchWrapParams(top = 10))
        }
        refreshDashboard()
        return section("Rapport quotidien parental", container)
    }

    private fun dailyEmailReportSettingsSection(): View {
        val addressInput = EditText(this).apply {
            hint = "Adresse Gmail"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setSingleLine(true)
            setText(EmailReportSettings.getAddress(this@MainActivity))
        }
        val passwordInput = EditText(this).apply {
            hint = "Mot de passe d'application Gmail"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val status = infoText(
            if (EmailReportSettings.isConfigured(this)) {
                "Gmail configuré. Rapport automatique chaque soir à 20 h 30."
            } else {
                "Non configuré. Aucun email ne sera envoyé."
            }
        )

        val saveButton = adminActionButton("Enregistrer la configuration Gmail") {
            val address = addressInput.text.toString().trim()
            val enteredPassword = passwordInput.text.toString().trim()
            val password = if (enteredPassword.isNotBlank()) {
                enteredPassword
            } else {
                EmailReportSettings.getPassword(this)
            }

            runCatching {
                EmailReportSettings.save(this, address, password)
            }.onSuccess {
                passwordInput.text.clear()
                status.text = "Gmail configuré. Rapport automatique chaque soir à 20 h 30."
                ensureScreenTimeWarningMonitoring()
                Toast.makeText(this, "Configuration Gmail enregistrée.", Toast.LENGTH_SHORT).show()
            }.onFailure { error ->
                Toast.makeText(
                    this,
                    error.message ?: "Impossible d'enregistrer la configuration Gmail.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        val testButton = adminActionButton("Envoyer un email de test") {
            if (!EmailReportSettings.isConfigured(this)) {
                Toast.makeText(this, "Enregistre d'abord la configuration Gmail.", Toast.LENGTH_LONG).show()
            } else {
                Thread {
                    val result = runCatching {
                        val address = EmailReportSettings.getAddress(this)
                        val password = EmailReportSettings.getPassword(this)
                        val used = ScreenTimeUsage.getScreenUsableDurationToday(this) ?: 0L
                        val apps = ScreenTimeUsage.getAppForegroundDurationsToday(this).orEmpty()
                        val html = DailyEmailReport.buildHtml(this, used, apps)
                        GmailSmtpSender.send(address, password, "Test Homey – rapport parental", html)
                    }
                    runOnUiThread {
                        if (result.isSuccess) {
                            Toast.makeText(this, "Email de test envoyé.", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(
                                this,
                                "Échec de l'envoi : ${result.exceptionOrNull()?.message ?: "erreur Gmail"}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }.start()
            }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoText(
                "Homey enverra le rapport à cette même adresse à 20 h 30, uniquement si une application du téléphone a été utilisée. " +
                    "En cas d'absence de réseau, l'envoi sera retenté automatiquement."
            ))
            addView(addressInput, matchWrapParams(top = 8))
            addView(passwordInput, matchWrapParams(top = 6))
            addView(infoText(
                "Saisis ici un mot de passe d'application Google (16 caractères), pas le mot de passe habituel de ton compte. " +
                    "Il sera chiffré sur le téléphone."
            ), matchWrapParams(top = 6))
            addView(saveButton, matchWrapParams(top = 8))
            addView(testButton, matchWrapParams(top = 4))
            addView(status, matchWrapParams(top = 8))
        }
        return section("Envoi du rapport par email", container)
    }

    private fun headphoneVolumeLimitSection(): View {
        val currentLimit = preferences.getHeadphoneVolumeLimitPercent()
        val valueLabel = infoText("Plafond actuel : $currentLimit % du volume maximal.")
        val volumeSlider = SeekBar(this).apply {
            max = 90
            progress = currentLimit - 10
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val percent = progress + 10
                    valueLabel.text = "Plafond actuel : $percent % du volume maximal."
                    preferences.setHeadphoneVolumeLimitPercent(percent)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    Toast.makeText(
                        this@MainActivity,
                        "Limite de volume enregistrée",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            })
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoText(
                "Règle le volume maximal lorsque des écouteurs sont connectés. " +
                    "La limite concerne les écouteurs filaires, USB-C et les casques Bluetooth reconnus. " +
                    "Le haut-parleur du téléphone n'est pas limité. " +
                    "La correction du volume est automatique lorsque le niveau dépasse le plafond."
            ))
            addView(valueLabel, matchWrapParams(top = 8))
            addView(volumeSlider, matchWrapParams(top = 2))
            addView(infoText("10 % = très bas · 100 % = aucune réduction"), matchWrapParams(top = 2))
        }
        return section("Volume maximal des écouteurs", container)
    }

    private fun screenTimeRulesSection(): View {
        val weekdayInput = EditText(this).apply {
            hint = "Ex. : 120 (0 = aucune limite)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            val saved = preferences.getWeekdayScreenLimitMinutes()
            setText(if (saved > 0) saved.toString() else "")
        }
        val weekendInput = EditText(this).apply {
            hint = "Ex. : 180 (0 = aucune limite)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            val saved = preferences.getWeekendScreenLimitMinutes()
            setText(if (saved > 0) saved.toString() else "")
        }
        val status = infoText("")

        fun refreshDisplay() {
            val usedMillis = getScreenUsableDurationToday()
            if (usedMillis == null) {
                status.text = "Temps consommé indisponible. Vérifie que l'accès aux statistiques d'utilisation est autorisé."
                return
            }
            ScreenTimeHistory.saveToday(this, usedMillis)

            val today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
            val isWeekend = today == Calendar.SATURDAY || today == Calendar.SUNDAY
            val limit = if (isWeekend) {
                preferences.getWeekendScreenLimitMinutes()
            } else {
                preferences.getWeekdayScreenLimitMinutes()
            }
            val dayType = if (isWeekend) "week-end" else "jour de semaine"
            val usedText = formatDuration(usedMillis)
            status.text = if (limit > 0) {
                val remainingMillis = (limit * 60_000L - usedMillis).coerceAtLeast(0L)
                "Aujourd'hui ($dayType) : $usedText sur $limit min.\n" +
                    if (remainingMillis > 0L) {
                        "Temps restant : " + formatDuration(remainingMillis) + "."
                    } else {
                        "Plafond quotidien atteint."
                    }
            } else {
                "Aujourd'hui ($dayType) : $usedText consommées. Aucun plafond n'est activé."
            }
        }

        val saveButton = adminActionButton("Enregistrer les plafonds") {
            fun parseLimit(input: EditText): Int? {
                val raw = input.text.toString().trim()
                if (raw.isEmpty()) return 0
                return raw.toIntOrNull()?.takeIf { it in 0..720 }
            }

            val weekday = parseLimit(weekdayInput)
            if (weekday == null) {
                weekdayInput.error = "Saisis une durée entre 0 et 720 minutes."
                return@adminActionButton
            }
            val weekend = parseLimit(weekendInput)
            if (weekend == null) {
                weekendInput.error = "Saisis une durée entre 0 et 720 minutes."
                return@adminActionButton
            }

            preferences.setWeekdayScreenLimitMinutes(weekday)
            preferences.setWeekendScreenLimitMinutes(weekend)
            ScreenTimeWarningService.resetWarningState(this)
            ensureScreenTimeWarningMonitoring()
            Toast.makeText(this, "Plafonds enregistrés", Toast.LENGTH_SHORT).show()
            refreshDisplay()
        }
        val refreshButton = adminActionButton("Actualiser le temps consommé") {
            refreshDisplay()
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoText(
                "Le temps consommé correspond à l'écran allumé et déverrouillé. " +
                    "L'écoute Deezer écran éteint reste indépendante et n'est pas incluse. " +
                    "Avec le mode Device Owner activé, les applications autorisées sont suspendues lorsque le plafond (prolongations comprises) est atteint. Sans ce mode, Homey affiche uniquement les avertissements. " +
                    "Laisse un champ vide ou saisis 0 pour ne pas appliquer de limite."
            ))
            addView(infoText("Du lundi au vendredi (minutes)"), matchWrapParams(top = 8))
            addView(weekdayInput, matchWrapParams(top = 2))
            addView(infoText("Samedi et dimanche (minutes)"), matchWrapParams(top = 8))
            addView(weekendInput, matchWrapParams(top = 2))
            addView(status, matchWrapParams(top = 8))
            addView(saveButton, matchWrapParams(top = 8))
            addView(refreshButton, matchWrapParams(top = 4))
        }
        refreshDisplay()
        return section("Règles de temps d'écran", container)
    }

    private fun screenTimeHistorySection(): View {
        val historyStatus = infoText("")

        fun refreshHistory() {
            getScreenUsableDurationToday()?.let { ScreenTimeHistory.saveToday(this, it) }
            getAppForegroundDurationsToday()?.let {
                ScreenTimeHistory.saveTodayAppDurations(this, it)
            }

            val records = ScreenTimeHistory.getRecentRecords(this, 7)
            val dailyText = if (records.isEmpty()) {
                "Aucun historique quotidien enregistré pour le moment."
            } else {
                records.joinToString("\n") { record ->
                    val date = runCatching {
                        SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(record.dateKey)
                    }.getOrNull()
                    val label = date?.let {
                        SimpleDateFormat("EEE dd/MM", Locale.getDefault()).format(it)
                    } ?: record.dateKey
                    "$label : ${formatDuration(record.durationMillis)}"
                }
            }

            val appTotals = ScreenTimeHistory.getRecentAppTotals(this, 7)
            val appText = if (appTotals.isEmpty()) {
                "Pas encore de données par application."
            } else {
                appTotals.entries
                    .sortedByDescending { it.value }
                    .take(10)
                    .joinToString("\n") { (packageName, duration) ->
                        val appLabel = launchableApps.firstOrNull {
                            it.packageName == packageName
                        }?.label ?: packageName
                        "$appLabel : ${formatDuration(duration)}"
                    }
            }
            val extraGrants = ExtraTimeHistory.getRecentGrants(this, 7)
            val extraText = if (extraGrants.isEmpty()) {
                "Aucune prolongation accordée."
            } else {
                extraGrants.joinToString("\n") { grant ->
                    val date = runCatching {
                        SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(grant.dateKey)
                    }.getOrNull()
                    val label = date?.let {
                        SimpleDateFormat("EEE dd/MM", Locale.getDefault()).format(it)
                    } ?: grant.dateKey
                    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(grant.grantedAtMillis))
                    "$label à $time : +${grant.minutes} min"
                }
            }
            historyStatus.text = "Temps d'écran global (7 derniers jours) :\n$dailyText" +
                "\n\nTemps par application (7 derniers jours, 10 premières) :\n$appText" +
                "\n\nTemps supplémentaire accordé (7 derniers jours) :\n$extraText"
        }

        val refreshButton = adminActionButton("Actualiser l'historique") {
            refreshHistory()
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoText(
                "Récapitulatif des 7 derniers jours. Les données sont conservées localement " +
                    "sur le téléphone pendant 30 jours. Une journée sans donnée n'apparaît pas."
            ))
            addView(historyStatus, matchWrapParams(top = 8))
            addView(refreshButton, matchWrapParams(top = 8))
        }
        refreshHistory()
        return section("Historique du temps d'écran", container)
    }

    private fun appTimeLimitsSection(selectedPackages: Set<String>): View {
        val selectedApps = launchableApps.filter { it.packageName in selectedPackages }
        val fields = linkedMapOf<String, EditText>()
        val usageLabels = linkedMapOf<String, TextView>()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        container.addView(infoText(
            "Définis ici une durée maximale quotidienne pour chaque application autorisée. " +
                "Laisse le champ vide ou saisis 0 pour ne pas appliquer de limite. " +
                "Ces plafonds sont enregistrés séparément du plafond global."
        ))

        if (selectedApps.isEmpty()) {
            container.addView(infoText(
                "Aucune application n'est actuellement autorisée. " +
                    "Coche d'abord les applications dans la liste en bas de cet écran."
            ), matchWrapParams(top = 8))
        } else {
            selectedApps.forEach { app ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(8), 0, dp(4))
                }
                row.addView(TextView(this).apply {
                    text = app.label
                    textSize = 15f
                    setTextColor(COLOR_TEXT)
                    typeface = Typeface.DEFAULT_BOLD
                })
                val input = EditText(this).apply {
                    hint = "Limite quotidienne en minutes (0 = aucune)"
                    inputType = InputType.TYPE_CLASS_NUMBER
                    setSingleLine(true)
                    val current = preferences.getDailyAppLimitMinutes(app.packageName)
                    setText(if (current > 0) current.toString() else "")
                }
                fields[app.packageName] = input
                row.addView(input, matchWrapParams(top = 2))
                val usageLabel = infoText("Utilisé aujourd'hui : calcul en cours…")
                usageLabels[app.packageName] = usageLabel
                row.addView(usageLabel, matchWrapParams(top = 2))
                container.addView(row, matchWrapParams(top = 4))
            }
        }

        fun refreshAppUsage() {
            val durations = getAppForegroundDurationsToday()
            usageLabels.forEach { (packageName, label) ->
                if (durations == null) {
                    label.text = "Temps utilisé indisponible : autorise l'accès aux statistiques d'utilisation."
                } else {
                    val used = durations[packageName] ?: 0L
                    val limit = preferences.getDailyAppLimitMinutes(packageName)
                    label.text = if (limit > 0) {
                        val remaining = (limit * 60_000L - used).coerceAtLeast(0L)
                        "Utilisé aujourd'hui : ${formatDuration(used)} sur $limit min. " +
                            if (remaining > 0L) "Restant : ${formatDuration(remaining)}." else "Limite atteinte."
                    } else {
                        "Utilisé aujourd'hui : ${formatDuration(used)}. Aucune limite."
                    }
                }
            }
        }

        val saveButton = adminActionButton("Enregistrer les limites par application") {
            val parsed = fields.mapValues { (_, input) ->
                val raw = input.text.toString().trim()
                if (raw.isEmpty()) 0 else raw.toIntOrNull() ?: -1
            }
            val invalid = fields.entries.firstOrNull { (packageName, _) ->
                val value = parsed[packageName] ?: 0
                value !in 0..720
            }
            if (invalid != null) {
                invalid.value.error = "Saisis une durée entre 1 et 720 minutes, ou laisse vide."
                return@adminActionButton
            }

            parsed.forEach { (packageName, minutes) ->
                preferences.setDailyAppLimitMinutes(packageName, minutes)
            }
            Toast.makeText(this, "Limites par application enregistrées", Toast.LENGTH_SHORT).show()
        }
        container.addView(saveButton, matchWrapParams(top = 10))
        container.addView(adminActionButton("Actualiser le temps par application") {
            refreshAppUsage()
        }, matchWrapParams(top = 6))
        refreshAppUsage()
        return section("Limites quotidiennes par application", container)
    }

    private fun getAppForegroundDurationsToday(): Map<String, Long>? =
        ScreenTimeUsage.getAppForegroundDurationsToday(this)

    private fun getScreenUsableDurationToday(): Long? =
        ScreenTimeUsage.getScreenUsableDurationToday(this)

    private fun timeTrackingDiagnosticSection(): View {
        val usageStatus = infoText("")
        val mediaStatus = infoText("")
        val screenStatus = infoText("")

        val usageButton = adminActionButton("Autoriser l'accès aux statistiques d'utilisation") {
            runCatching {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }.onFailure {
                Toast.makeText(this, R.string.toast_open_settings_failed, Toast.LENGTH_LONG).show()
            }
        }
        val refreshButton = adminActionButton("Actualiser le diagnostic") {
            refreshUsageDiagnostic(usageStatus, screenStatus)
            refreshMediaDiagnostic(mediaStatus)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoText(
                "Diagnostic uniquement : aucune limite ni aucun blocage n'est encore appliqué. " +
                    "L'accès aux statistiques permet de mesurer l'utilisation des applications. " +
                    "Sans accès aux notifications, Android ne donne pas directement l'état lecture/pause des autres applications. " +
                    "Ce diagnostic teste une piste indirecte : les services Android maintenus au premier plan par Deezer. " +
                    "Cela ne prouve pas à lui seul que la musique est en lecture."
            ))
            addView(usageStatus, matchWrapParams(top = 10))
            addView(screenStatus, matchWrapParams(top = 6))
            addView(usageButton, matchWrapParams(top = 8))
            addView(mediaStatus, matchWrapParams(top = 10))
            addView(refreshButton, matchWrapParams(top = 8))
            addView(infoText("La remise à zéro crée un nouveau point de départ aujourd'hui et efface l'historique enregistré dans Homey. Les réglages et les applications autorisées sont conservés."), matchWrapParams(top = 14))
            addView(adminActionButton("Remettre à zéro les compteurs") {
                confirmResetUsageCounters()
            }, matchWrapParams(top = 6))
        }

        refreshUsageDiagnostic(usageStatus, screenStatus)
        refreshMediaDiagnostic(mediaStatus)
        return section("Diagnostic du temps d'écran et de Deezer", container)
    }

    private fun confirmResetUsageCounters() {
        AlertDialog.Builder(this)
            .setTitle("Remettre les compteurs à zéro ?")
            .setMessage("Les compteurs et l'historique d'utilisation de Homey seront remis à zéro. Les limites, les applications autorisées, le PIN et les autres réglages seront conservés.")
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Remettre à zéro") { _, _ ->
                ScreenTimeUsage.resetTodayCounters(this)
                ScreenTimeHistory.clearAll(this)
                preferences.resetExtraTimeGrants()
                getSharedPreferences(GLOBAL_LIMIT_STATE_PREFS, Context.MODE_PRIVATE)
                    .edit().clear().apply()
                getSharedPreferences(
                    ScreenTimeWarningService.APP_LIMIT_STATE_PREFS,
                    Context.MODE_PRIVATE
                ).edit().clear().apply()
                ScreenTimeWarningService.resetWarningState(this)
                getSystemService(android.app.NotificationManager::class.java)?.apply {
                    cancel(ScreenTimeWarningService.TEN_MINUTE_NOTIFICATION_ID)
                    cancel(ScreenTimeWarningService.TWO_MINUTE_NOTIFICATION_ID)
                    cancel(ScreenTimeWarningService.EXPIRED_NOTIFICATION_ID)
                }
                ensureScreenTimeWarningMonitoring()
                val serviceIntent = Intent(this, ScreenTimeWarningService::class.java)
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
                    else startService(serviceIntent)
                }
                Toast.makeText(this, "Compteurs Homey remis à zéro.", Toast.LENGTH_LONG).show()
            }
            .show()
    }

    private fun hasUsageStatsAccess(): Boolean =
        ScreenTimeUsage.hasUsageStatsAccess(this)

    private fun refreshUsageDiagnostic(usageStatus: TextView, screenStatus: TextView) {
        if (!hasUsageStatsAccess()) {
            usageStatus.text = "Statistiques d'utilisation : autorisation non accordée."
            screenStatus.text = "Temps écran : non mesurable tant que l'autorisation n'est pas accordée."
            return
        }

        val now = System.currentTimeMillis()
        val windowStart = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val queryStart = windowStart - 24L * 60L * 60L * 1000L

        runCatching {
            val manager = getSystemService(UsageStatsManager::class.java)
            val events = manager.queryEvents(queryStart, now)
            val event = UsageEvents.Event()
            val appDurations = mutableMapOf<String, Long>()
            // Track resumed activities by class name, not a counter: Android can emit
            // lifecycle events that are not perfectly paired on some OEM builds.
            val resumedActivities = mutableMapOf<String, MutableSet<String>>()
            val appForegroundSince = mutableMapOf<String, Long>()

            var screenInteractive = false
            var deviceUnlocked = false
            var screenUsableSince: Long? = null
            var screenUsableDuration = 0L

            fun addAppInterval(packageName: String, from: Long, until: Long) {
                val clippedStart = maxOf(from, windowStart)
                val clippedEnd = minOf(until, now)
                if (clippedEnd > clippedStart) {
                    appDurations[packageName] =
                        (appDurations[packageName] ?: 0L) + (clippedEnd - clippedStart)
                }
            }

            fun updateScreenInterval(timestamp: Long) {
                val shouldCount = screenInteractive && deviceUnlocked
                if (shouldCount && screenUsableSince == null) {
                    screenUsableSince = timestamp
                } else if (!shouldCount && screenUsableSince != null) {
                    val from = screenUsableSince!!
                    val clippedStart = maxOf(from, windowStart)
                    val clippedEnd = minOf(timestamp, now)
                    if (clippedEnd > clippedStart) screenUsableDuration += clippedEnd - clippedStart
                    screenUsableSince = null
                }
            }

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val timestamp = event.timeStamp
                val packageName = event.packageName.orEmpty()

                when (event.eventType) {
                    UsageEvents.Event.SCREEN_INTERACTIVE -> {
                        screenInteractive = true
                        updateScreenInterval(timestamp)
                    }
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                        screenInteractive = false
                        updateScreenInterval(timestamp)
                    }
                    UsageEvents.Event.KEYGUARD_HIDDEN -> {
                        deviceUnlocked = true
                        updateScreenInterval(timestamp)
                    }
                    UsageEvents.Event.KEYGUARD_SHOWN -> {
                        deviceUnlocked = false
                        updateScreenInterval(timestamp)
                    }
                }

                if (packageName.isBlank()) continue

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val activityName = event.className ?: packageName
                    val activeForPackage = resumedActivities.getOrPut(packageName) { mutableSetOf() }
                    when (event.eventType) {
                        UsageEvents.Event.ACTIVITY_RESUMED -> {
                            val wasEmpty = activeForPackage.isEmpty()
                            activeForPackage.add(activityName)
                            if (wasEmpty && activeForPackage.isNotEmpty()) {
                                appForegroundSince[packageName] = timestamp
                            }
                        }
                        UsageEvents.Event.ACTIVITY_PAUSED -> {
                            activeForPackage.remove(activityName)
                            if (activeForPackage.isEmpty()) {
                                resumedActivities.remove(packageName)
                                appForegroundSince.remove(packageName)?.let {
                                    addAppInterval(packageName, it, timestamp)
                                }
                            }
                        }
                    }
                } else {
                    when (event.eventType) {
                        UsageEvents.Event.MOVE_TO_FOREGROUND ->
                            appForegroundSince[packageName] = timestamp
                        UsageEvents.Event.MOVE_TO_BACKGROUND ->
                            appForegroundSince.remove(packageName)?.let {
                                addAppInterval(packageName, it, timestamp)
                            }
                    }
                }
            }

            appForegroundSince.forEach { (pkg, since) -> addAppInterval(pkg, since, now) }
            updateScreenInterval(now)
            screenUsableSince?.let { since ->
                val clippedStart = maxOf(since, windowStart)
                if (now > clippedStart) screenUsableDuration += now - clippedStart
            }

            val sortedApps = appDurations.toList()
                .filter { it.second > 0L }
                .sortedByDescending { it.second }
            val deezerTime = sortedApps.firstOrNull {
                it.first == "deezer.android.app" || it.first == "com.deezer.android.app"
            }?.second ?: 0L

            val appLines = sortedApps.take(6).map { (pkg, duration) ->
                val label = runCatching {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                }.getOrDefault(pkg)
                label + " : " + formatDuration(duration)
            }
            usageStatus.text = buildString {
                append("Utilisation des applications depuis minuit (événements) :\n")
                if (appLines.isEmpty()) append("Aucune donnée remontée par Android.")
                else append(appLines.joinToString("\n"))
                append("\n\nDeezer au premier plan : " + formatDuration(deezerTime))
            }

            screenStatus.text =
                "Écran utilisé et déverrouillé estimé depuis minuit : " + formatDuration(screenUsableDuration) +
                    " (calcul à partir des événements Android ; à comparer au Bien-être numérique OPPO)."
        }.onFailure {
            usageStatus.text = "Erreur de lecture des statistiques : " + it.javaClass.simpleName
            screenStatus.text = "Temps écran indisponible."
        }
    }
    private fun refreshMediaDiagnostic(mediaStatus: TextView) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            mediaStatus.text = "Suivi Deezer indirect : Android 10 ou supérieur est nécessaire pour ce test."
            return
        }

        val deezerPackages = setOf("deezer.android.app", "com.deezer.android.app")
        val now = System.currentTimeMillis()
        val dayStart = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        runCatching {
            val manager = getSystemService(UsageStatsManager::class.java)
            val events = manager.queryEvents(dayStart, now)
            val event = UsageEvents.Event()
            val activeServices = mutableMapOf<String, Long>()
            val durations = mutableMapOf<String, Long>()

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val pkg = event.packageName.orEmpty()
                if (pkg !in deezerPackages) continue
                val serviceName = event.className ?: "Service Deezer"
                when (event.eventType) {
                    UsageEvents.Event.FOREGROUND_SERVICE_START -> {
                        activeServices.putIfAbsent(serviceName, event.timeStamp)
                    }
                    UsageEvents.Event.FOREGROUND_SERVICE_STOP -> {
                        activeServices.remove(serviceName)?.let { startedAt ->
                            val elapsed = (event.timeStamp - startedAt).coerceAtLeast(0L)
                            durations[serviceName] = (durations[serviceName] ?: 0L) + elapsed
                        }
                    }
                }
            }

            activeServices.forEach { (serviceName, startedAt) ->
                val elapsed = (now - startedAt).coerceAtLeast(0L)
                durations[serviceName] = (durations[serviceName] ?: 0L) + elapsed
            }

            if (durations.isEmpty()) {
                mediaStatus.text =
                    "Services Deezer : aucun événement de service au premier plan détecté depuis minuit. " +
                    "Lance Deezer et actualise pendant la lecture."
            } else {
                val lines = durations.entries
                    .sortedByDescending { it.value }
                    .map { (serviceName, elapsed) ->
                        val state = if (serviceName in activeServices) "ENCORE ACTIF" else "terminé"
                        "$serviceName : ${formatDuration(elapsed)} ($state)"
                    }
                mediaStatus.text =
                    "Services Deezer détectés depuis minuit :\\n" +
                    lines.joinToString("\\n") +
                    "\\n\\nAttention : durée de service Android, pas une mesure certaine de l'écoute audio."
            }
        }.onFailure {
            mediaStatus.text = "Lecture des événements Deezer impossible : " + it.javaClass.simpleName
        }
    }

    private fun formatDuration(durationMs: Long): String {
        val totalMinutes = durationMs.coerceAtLeast(0L) / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return if (hours > 0) hours.toString() + " h " + minutes + " min" else minutes.toString() + " min"
    }

    private fun internetWhitelistSection(domains: MutableSet<String>): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val explanation = infoText(
            "Seuls les domaines enregistrés et leurs sous-domaines seront accessibles. " +
                "Tout le reste est bloqué. La liste est vide par défaut."
        )
        val domainInput = textInput("exemple.fr")
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun refreshDomainList() {
            listContainer.removeAllViews()
            if (domains.isEmpty()) {
                listContainer.addView(infoText("Aucun site autorisé pour le moment."))
                return
            }
            domains.sorted().forEach { domain ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                val name = TextView(this).apply {
                    text = domain
                    textSize = 15f
                    setTextColor(COLOR_TEXT)
                }
                val remove = Button(this).apply {
                    text = "Supprimer"
                    setAllCaps(false)
                    setOnClickListener {
                        domains.remove(domain)
                        refreshDomainList()
                    }
                }
                row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(remove)
                listContainer.addView(row, matchWrapParams(top = 3, bottom = 3))
            }
        }

        val addButton = adminActionButton("Ajouter le domaine") {
            val domain = com.homecage.kiosk.web.WebDomainPolicy.normalizeDomain(
                domainInput.text.toString()
            )
            if (domain == null) {
                domainInput.error = "Domaine invalide (ex. exemple.fr)"
            } else if (!domains.add(domain)) {
                domainInput.error = "Ce domaine est déjà dans la liste"
            } else {
                domainInput.text.clear()
                refreshDomainList()
            }
        }

        container.addView(explanation)
        container.addView(domainInput, matchWrapParams(top = 8))
        container.addView(addButton, matchWrapParams(top = 6, bottom = 8))
        container.addView(listContainer)
        refreshDomainList()
        return section("Sites autorisés", container)
    }

    private fun pinSection(): View {
        val currentPin = pinInput(getString(R.string.current_pin_hint))
        val newPin = pinInput(getString(R.string.new_pin_hint))
        lateinit var button: Button
        button = adminActionButton(getString(R.string.button_change_pin)) {
            val current = currentPin.text.toString()
            val new = newPin.text.toString()
            when {
                current.length !in 4..12 || current.any { !it.isDigit() } ->
                    currentPin.error = getString(R.string.error_enter_current_pin)
                new.length !in 4..12 || new.any { !it.isDigit() } ->
                    newPin.error = getString(R.string.error_enter_4_12_digits)
                else -> changePinInBackground(
                    current = current,
                    new = new,
                    currentPinInput = currentPin,
                    newPinInput = newPin,
                    button = button
                )
            }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(currentPin, matchWrapParams(top = 8))
            addView(newPin, matchWrapParams(top = 8))
            if (preferences.isDefaultPin()) {
                addView(infoText(getString(R.string.default_pin_warning)))
            }
            addView(button, matchWrapParams(top = 12))
        }
        currentPin.post { currentPin.transformationMethod = PasswordTransformationMethod.getInstance() }
        newPin.post { newPin.transformationMethod = PasswordTransformationMethod.getInstance() }
        return section(getString(R.string.section_admin_pin), container)
    }

    private fun verifyAdminPinInBackground(
        pin: String,
        onComplete: (isValid: Boolean, errorMessage: String?) -> Unit
    ) {
        if (pinWorkInFlight) return
        pinWorkInFlight = true

        Thread {
            val result = runCatching { preferences.verifyPin(pin) }
            runOnUiThread {
                pinWorkInFlight = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                onComplete(
                    result.getOrDefault(false),
                    result.exceptionOrNull()?.message?.let {
                        getString(R.string.error_pin_check_failed, it)
                    }
                )
            }
        }.start()
    }

    private fun changePinInBackground(
        current: String,
        new: String,
        currentPinInput: EditText,
        newPinInput: EditText,
        button: Button
    ) {
        if (pinWorkInFlight) return
        pinWorkInFlight = true
        button.isEnabled = false
        currentPinInput.isEnabled = false
        newPinInput.isEnabled = false
        val defaultErrorMessage = getString(R.string.error_pin_change_default)

        Thread {
            val result = runCatching {
                if (!preferences.verifyPin(current)) {
                    PinChangeResult(currentPinIsWrong = true)
                } else {
                    preferences.setPin(new)
                    PinChangeResult(success = true)
                }
            }.getOrElse { error ->
                PinChangeResult(errorMessage = error.message ?: defaultErrorMessage)
            }

            runOnUiThread {
                pinWorkInFlight = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                button.isEnabled = true
                currentPinInput.isEnabled = true
                newPinInput.isEnabled = true

                when {
                    result.success -> {
                        currentPinInput.text.clear()
                        newPinInput.text.clear()
                        Toast.makeText(this, R.string.toast_pin_changed, Toast.LENGTH_SHORT).show()
                    }
                    result.currentPinIsWrong -> currentPinInput.error = getString(R.string.error_wrong_pin)
                    else -> Toast.makeText(
                        this,
                        getString(R.string.error_pin_change_failed, result.errorMessage),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    private fun languageSection(): View {
        val languages = AppLocaleManager.supportedLanguages
        var selectedLanguageTag = preferences.getAppLanguageTag()
        val labels = languages.map { language ->
            if (language.tag == AppLocaleManager.SYSTEM_LANGUAGE_TAG) {
                getString(R.string.language_system)
            } else {
                language.label
            }
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                labels
            ).also { adapter ->
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(languages.indexOfFirst { it.tag == selectedLanguageTag }.coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    selectedLanguageTag = languages.getOrNull(position)?.tag
                        ?: AppLocaleManager.SYSTEM_LANGUAGE_TAG
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        val saveButton = adminActionButton(getString(R.string.button_save_language)) {
            preferences.setAppLanguageTag(selectedLanguageTag)
            Toast.makeText(this, R.string.toast_language_saved, Toast.LENGTH_SHORT).show()
            recreate()
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoText(getString(R.string.language_info)))
            addView(spinner, matchWrapParams(top = 8))
            addView(saveButton, matchWrapParams(top = 10))
        }
        return section(getString(R.string.section_language), container)
    }

    private fun kioskHeader(onAdminClick: () -> Unit): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(12))
            setBackgroundColor(HomeCageColors.Background)
        }
        val clockColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val clock = TextView(this).apply {
            textSize = 30f
            gravity = Gravity.START
            setTextColor(HomeCageColors.TextPrimary)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        }
        val date = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(HomeCageColors.TextSecondary)
            maxLines = 1
        }
        clockView = clock
        clock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        date.text = SimpleDateFormat("dd/MM/yy", Locale.getDefault()).format(Date())
        clockHandler.removeCallbacks(clockTick)
        clockHandler.post(clockTick)

        clockColumn.addView(clock)
        clockColumn.addView(date)
        layout.addView(clockColumn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layout.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        batteryView = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(HomeCageColors.TextPrimary)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9), dp(7), dp(9), dp(7))
            background = roundedBackground(HomeCageColors.CardRaised, HomeCageColors.Border, radiusDp = 16)
            maxLines = 1
        }
        updateBatteryIndicator()
        layout.addView(batteryView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(8)
        })
        layout.addView(adminPillButton(onAdminClick))
        return layout
    }

    private fun updateBatteryIndicator() {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return
        val percent = (level * 100f / scale).roundToInt()
        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        batteryView?.text = (if (charging) "⚡ " else "🔋 ") + "$percent %"
    }

    private fun adminPillButton(onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.home_admin_content_description)
            setPadding(dp(12), 0, dp(14), 0)
            background = roundedBackground(HomeCageColors.CardRaised, HomeCageColors.Border, radiusDp = 20)
            setOnClickListener { onClick() }

            addView(statusDot(sizeDp = 8), LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(8)
            })
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.action_admin)
                textSize = 14f
                setTextColor(HomeCageColors.TextPrimary)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
            })
        }

    private fun statusStrip(allowedAppsCount: Int): View {
        val status = allowedAppsLabel(allowedAppsCount)
        return homeCardContainer(minHeightDp = 56, radiusDp = 22).apply {
            contentDescription = status
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                addView(statusDot(sizeDp = 10), LinearLayout.LayoutParams(dp(10), dp(10)))
            }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(8) })
            addView(TextView(this@MainActivity).apply {
                text = status
                textSize = 14f
                setTextColor(HomeCageColors.TextSecondary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun homeSectionTitle(text: String): View =
        TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(HomeCageColors.AccentGreen)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            setPadding(dp(2), dp(18), dp(2), dp(8))
        }

    private fun allowedAppCard(app: LaunchableApp): View {
        val row = homeCardContainer(minHeightDp = 82, radiusDp = 22).apply {
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.home_allowed_app_content_description, app.label)
            setOnClickListener { launchApp(app) }
        }
        val textColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val name = TextView(this).apply {
            text = app.label
            textSize = 17f
            setTextColor(HomeCageColors.TextPrimary)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val label = TextView(this).apply {
            text = getString(R.string.home_allowed_app_label)
            textSize = 12f
            setTextColor(HomeCageColors.TextSecondary)
            maxLines = 1
        }
        textColumn.addView(name)
        textColumn.addView(label)

        row.addView(appIconBadge(app), LinearLayout.LayoutParams(dp(56), dp(56)).apply {
            marginEnd = dp(14)
        })
        row.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(chevronView())
        return row
    }

    private fun emptyStateCard(text: String): View =
        homeCardContainer(minHeightDp = 72, radiusDp = 22).apply {
            addView(TextView(this@MainActivity).apply {
                this.text = text
                textSize = 15f
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(HomeCageColors.TextSecondary)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

    private fun lockdownCard(): View =
        homeCardContainer(minHeightDp = 180, radiusDp = 24).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBackground(HomeCageColors.CardRaised, HomeCageColors.WarningRed, radiusDp = 24)
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.home_lockdown_title)
                textSize = 22f
                setTextColor(HomeCageColors.TextPrimary)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.home_lockdown_message)
                textSize = 15f
                setTextColor(HomeCageColors.TextSecondary)
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, 0)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

    private fun homeCardContainer(minHeightDp: Int, radiusDp: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(minHeightDp)
            background = roundedBackground(HomeCageColors.Card, HomeCageColors.Border, radiusDp = radiusDp)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, dp(5), 0, dp(7))
            }
        }

    private fun appIconBadge(app: LaunchableApp): View =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = roundedBackground(HomeCageColors.CardRaised, HomeCageColors.Border, radiusDp = 16)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(app.icon)
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
        }

    private fun chevronView(): TextView =
        TextView(this).apply {
            text = "\u203a"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(HomeCageColors.AccentGreen)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(48)).apply {
                marginStart = dp(8)
            }
        }

    private fun statusDot(sizeDp: Int): View =
        View(this).apply {
            background = roundedBackground(HomeCageColors.AccentGreen, HomeCageColors.AccentGreen, radiusDp = sizeDp / 2)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    private fun allowedAppsLabel(count: Int): String =
        getString(
            if (count == 1) R.string.home_apps_allowed_one else R.string.home_apps_allowed_many,
            count
        )

    private fun appCheckRow(app: LaunchableApp, selectedPackages: MutableSet<String>): View {
        val row = rowContainer()
        val checkBox = CheckBox(this).apply {
            isChecked = app.packageName in selectedPackages
            setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) {
                    selectedPackages.add(app.packageName)
                } else {
                    selectedPackages.remove(app.packageName)
                }
            }
        }
        val textColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val label = TextView(this).apply {
            text = app.label
            textSize = 16f
            setTextColor(COLOR_TEXT)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
        }
        val packageName = TextView(this).apply {
            text = if (app.isSystem) {
                "${app.packageName}  ${getString(R.string.system_badge)}"
            } else {
                app.packageName
            }
            textSize = 12f
            setTextColor(COLOR_MUTED)
            maxLines = 2
        }
        textColumn.addView(label)
        textColumn.addView(packageName)

        row.addView(checkBox)
        row.addView(appIcon(app))
        row.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.setOnClickListener {
            checkBox.isChecked = !checkBox.isChecked
        }
        return row
    }

    private fun adminHeader(onBack: () -> Unit, onSave: () -> Unit): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(14), dp(12), dp(10))
            setBackgroundColor(COLOR_SURFACE)
        }
        val back = Button(this).apply {
            text = getString(R.string.action_back)
            setAllCaps(false)
            setOnClickListener { onBack() }
        }
        val title = TextView(this).apply {
            text = getString(R.string.action_admin)
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(COLOR_TEXT)
            typeface = Typeface.DEFAULT_BOLD
        }
        val save = Button(this).apply {
            text = getString(R.string.action_save)
            setAllCaps(false)
            setOnClickListener { onSave() }
        }
        layout.addView(back)
        layout.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        layout.addView(save)
        return layout
    }

    private fun collapsibleAdminSection(title: String, details: View): View {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(details)
        }
        val toggle = TextView(this).apply {
            text = "▶  $title"
            textSize = 14f
            setTextColor(HomeCageColors.TextPrimary)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = roundedBackground(
                HomeCageColors.CardRaised,
                HomeCageColors.Border,
                radiusDp = 14
            )
            isClickable = true
            isFocusable = true
        }
        toggle.setOnClickListener {
            val expanded = content.visibility != View.VISIBLE
            content.visibility = if (expanded) View.VISIBLE else View.GONE
            toggle.text = (if (expanded) "▼  " else "▶  ") + title
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toggle, matchWrapParams(top = 8, bottom = 4))
            addView(content, matchWrapParams(bottom = 4))
        }
    }

    private fun section(title: String, body: View): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBackground(COLOR_SURFACE, COLOR_BORDER)
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        val titleView = TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(COLOR_TEXT)
            typeface = Typeface.DEFAULT_BOLD
        }
        container.addView(titleView)
        container.addView(body, matchWrapParams(top = 8))
        return withMargins(container, top = 8, bottom = 10)
    }

    private fun sectionTitle(text: String): View =
        TextView(this).apply {
            this.text = text
            textSize = 18f
            setTextColor(COLOR_TEXT)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(2), dp(18), dp(2), dp(8))
        }

    private fun infoText(text: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(COLOR_MUTED)
            setLineSpacing(dp(2).toFloat(), 1.0f)
        }

    private fun adminActionButton(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            setAllCaps(false)
            setOnClickListener { onClick() }
        }

    private fun pinInput(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            // Use Android's password variation as well as an explicit password
            // transformation; numeric-only input is retained without exposing digits.
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            setSingleLine(true)
            // post() reapplies masking once the EditText is attached, as in the browser PIN dialog.
            post { transformationMethod = PasswordTransformationMethod.getInstance() }
        }

    private fun textInput(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 1
        }

    private fun appIcon(app: LaunchableApp): ImageView =
        ImageView(this).apply {
            setImageDrawable(app.icon)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                marginEnd = dp(12)
            }
        }

    private fun rowContainer(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBackground(COLOR_SURFACE, COLOR_BORDER)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, dp(5), 0, dp(5))
            }
        }

    private fun verticalRoot(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BACKGROUND)
        }

    private fun homeRoot(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HomeCageColors.Background)
        }

    private fun paddedDialogView(view: View): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(view)
        }

    private fun weightParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        )

    private fun matchWrapParams(top: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            if (top > 0) topMargin = dp(top)
            if (bottom > 0) bottomMargin = dp(bottom)
        }

    private fun withMargins(view: View, top: Int = 0, bottom: Int = 0): View {
        view.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }
        return view
    }

    private fun roundedBackground(
        color: Int,
        strokeColor: Int,
        radiusDp: Int = 8,
        strokeDp: Int = 1
    ): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(strokeDp), strokeColor)
        }

    private fun enterImmersiveMode() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private data class PinChangeResult(
        val success: Boolean = false,
        val currentPinIsWrong: Boolean = false,
        val errorMessage: String = ""
    )

    private enum class Screen {
        LAUNCHER,
        ADMIN
    }

    private companion object {
        const val ACTION_ACCESSIBILITY_DETAILS_SETTINGS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"
        const val REQUEST_NOTIFICATION_PERMISSION = 7401
        const val STATUS_SEPARATOR = "\u00b7"
        const val GLOBAL_LIMIT_STATE_PREFS = "screen_time_global_limit_state"
        const val KEY_GLOBAL_LIMIT_REACHED_DATE = "global_limit_reached_date"
        val COLOR_BACKGROUND: Int = Color.rgb(255, 249, 243)
        val COLOR_SURFACE: Int = Color.rgb(255, 255, 255)
        val COLOR_TEXT: Int = Color.rgb(38, 50, 56)
        val COLOR_MUTED: Int = Color.rgb(102, 116, 122)
        val COLOR_BORDER: Int = Color.rgb(228, 232, 229)
    }
}