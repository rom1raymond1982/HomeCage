package com.homecage.kiosk

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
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
import com.homecage.kiosk.web.InternetBrowserActivity
import com.homecage.kiosk.web.WebDomainPolicy
import java.text.SimpleDateFormat
import java.util.Date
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
    private val clockTick = object : Runnable {
        override fun run() {
            clockView?.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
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
                requestInternetAccess()
            },
            LinearLayout.LayoutParams(0, dp(108), 1f).apply {
                marginStart = dp(7)
                marginEnd = dp(7)
            }
        )
        content.addView(thirdRow)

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
    }

    private fun showAdminScreen() {
        currentScreen = Screen.ADMIN
        preferences.markAdminSessionUnlocked()
        refreshApps()

        val selectedPackages = preferences.getAllowedPackages().toMutableSet()
        val root = verticalRoot()
        root.addView(
            adminHeader(
                onBack = { showLauncherScreen() },
                onSave = {
                    preferences.setAllowedPackages(selectedPackages)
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
        content.addView(policyStatusSection())
        content.addView(languageSection())
        content.addView(fallbackProtectionSection())
        content.addView(pinSection())
        content.addView(internetPinSection())
        content.addView(webWhitelistSection())
        content.addView(sectionTitle(getString(R.string.section_allowed_apps)))

        if (launchableApps.isEmpty()) {
            content.addView(infoText(getString(R.string.empty_no_launchable_apps)))
        } else {
            launchableApps.forEach { app ->
                content.addView(appCheckRow(app, selectedPackages))
            }
        }

        content.addView(adminActionButton(getString(R.string.button_pause_kiosk_admin)) {
            policyManager.pauseKioskForAdmin(this)
            Toast.makeText(this, R.string.toast_kiosk_paused, Toast.LENGTH_LONG).show()
        })
        content.addView(adminActionButton(getString(R.string.button_disable_protection_remove)) {
            confirmRemoval()
        })

        setContentView(root)
        enterImmersiveMode()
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
        return section(getString(R.string.section_admin_pin), container)
    }

    private fun internetPinSection(): View {
        val newPin = pinInput("Nouveau PIN Internet (4 à 12 chiffres)")
        lateinit var button: Button
        button = adminActionButton(
            if (preferences.isInternetPinConfigured()) "Modifier le PIN Internet" else "Définir le PIN Internet"
        ) {
            val pin = newPin.text.toString()
            if (pin.length !in 4..12 || pin.any { !it.isDigit() }) {
                newPin.error = getString(R.string.error_enter_4_12_digits)
            } else if (!pinWorkInFlight) {
                pinWorkInFlight = true
                button.isEnabled = false
                newPin.isEnabled = false
                Thread {
                    val result = runCatching { preferences.setInternetPin(pin) }
                    runOnUiThread {
                        pinWorkInFlight = false
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        button.isEnabled = true
                        newPin.isEnabled = true
                        if (result.isSuccess) {
                            newPin.text.clear()
                            Toast.makeText(this, "PIN Internet enregistré.", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "Impossible d'enregistrer le PIN Internet.", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoText("Le PIN Internet est indépendant du PIN Admin. Il doit être défini ici avant le premier accès au navigateur."))
            addView(newPin, matchWrapParams(top = 8))
            addView(button, matchWrapParams(top = 8))
        }
        return section("Accès Internet", container)
    }

    private fun webWhitelistSection(): View {
        val domains = preferences.getAllowedWebDomains()
            .mapNotNull { WebDomainPolicy.normalizeDomain(it) }
            .toMutableSet()
        val domainList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val input = textInput("exemple.fr").apply {
            hint = "exemple.fr (sans https:// ni chemin)"
        }

        fun renderDomains() {
            domainList.removeAllViews()
            if (domains.isEmpty()) {
                domainList.addView(infoText("Aucun site autorisé : tout accès Internet reste bloqué."))
                return
            }
            domains.sorted().forEach { domain ->
                val row = rowContainer()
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
                        preferences.setAllowedWebDomains(domains)
                        renderDomains()
                    }
                }
                row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(remove)
                domainList.addView(row)
            }
        }

        val add = adminActionButton("Ajouter ce domaine") {
            val domain = WebDomainPolicy.normalizeDomain(input.text.toString())
            if (domain == null) {
                input.error = "Saisis un nom de domaine valide, par exemple wikipedia.org"
            } else {
                domains.add(domain)
                preferences.setAllowedWebDomains(domains)
                input.text.clear()
                renderDomains()
                Toast.makeText(this, "Domaine ajouté.", Toast.LENGTH_SHORT).show()
            }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoText("Un domaine autorise aussi ses sous-domaines. Exemple : wikipedia.org autorise fr.wikipedia.org, mais pas wikipedia.org.exemple.com. Seuls les sites HTTPS sont acceptés."))
            addView(input, matchWrapParams(top = 8))
            addView(add, matchWrapParams(top = 6, bottom = 8))
            addView(domainList)
        }
        renderDomains()
        return section("Liste blanche des sites", container)
    }

    private fun requestInternetAccess() {
        if (!preferences.isInternetPinConfigured()) {
            Toast.makeText(this, "Définis d'abord un PIN Internet dans le menu Admin.", Toast.LENGTH_LONG).show()
            return
        }

        val input = pinInput("PIN Internet")
        val dialog = AlertDialog.Builder(this)
            .setTitle("Accès Internet")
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
                openButton.isEnabled = false
                input.isEnabled = false
                verifyInternetPinInBackground(input.text.toString()) { valid ->
                    if (!dialog.isShowing) return@verifyInternetPinInBackground
                    input.isEnabled = true
                    openButton.isEnabled = input.text.length in 4..12
                    if (valid) {
                        dialog.dismiss()
                        startActivity(Intent(this, InternetBrowserActivity::class.java))
                    } else {
                        input.error = getString(R.string.error_wrong_pin)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun verifyInternetPinInBackground(pin: String, onComplete: (Boolean) -> Unit) {
        if (pinWorkInFlight) return
        pinWorkInFlight = true
        Thread {
            val valid = runCatching { preferences.verifyInternetPin(pin) }.getOrDefault(false)
            runOnUiThread {
                pinWorkInFlight = false
                if (!isFinishing && !isDestroyed) onComplete(valid)
            }
        }.start()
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
        layout.addView(adminPillButton(onAdminClick))
        return layout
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
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            maxLines = 1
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
        const val STATUS_SEPARATOR = "\u00b7"
        val COLOR_BACKGROUND: Int = Color.rgb(255, 249, 243)
        val COLOR_SURFACE: Int = Color.rgb(255, 255, 255)
        val COLOR_TEXT: Int = Color.rgb(38, 50, 56)
        val COLOR_MUTED: Int = Color.rgb(102, 116, 122)
        val COLOR_BORDER: Int = Color.rgb(228, 232, 229)
    }
}