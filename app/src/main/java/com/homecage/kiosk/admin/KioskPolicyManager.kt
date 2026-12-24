package com.homecage.kiosk.admin

import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import android.widget.Toast
import com.homecage.kiosk.R
import com.homecage.kiosk.protection.KioskPackagePolicy

class KioskPolicyManager(private val context: Context) {
    private val devicePolicyManager =
        context.getSystemService(DevicePolicyManager::class.java)
            ?: error("DevicePolicyManager is not available")
    private val activityManager =
        context.getSystemService(ActivityManager::class.java)
            ?: error("ActivityManager is not available")
    private val adminComponent =
        ComponentName(context, KioskDeviceAdminReceiver::class.java)

    companion object {
        private const val TAG = "HomeyAppSuspension"
    }

    fun isDeviceOwner(): Boolean =
        devicePolicyManager.isDeviceOwnerApp(context.packageName)

    fun isDeviceAdminActive(): Boolean =
        devicePolicyManager.isAdminActive(adminComponent)

    fun deviceAdminActivationIntent(): Intent =
        Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                context.getString(R.string.device_admin_explanation)
            )
        }

    fun setupCommand(): String =
        "adb shell dpm set-device-owner ${adminComponent.flattenToShortString()}"

    fun setHomeCommand(): String =
        "adb shell cmd package set-home-activity ${ComponentName(context, com.homecage.kiosk.MainActivity::class.java).flattenToShortString()}"

    private fun isKioskPausedForAdmin(): Boolean =
        context.getSharedPreferences("homey_kiosk_state", Context.MODE_PRIVATE)
            .getBoolean("paused_for_admin", false)

    fun isKioskPaused(): Boolean = isKioskPausedForAdmin()

    fun applyDeviceOwnerPolicies(allowedPackages: Set<String>, lockdownEnabled: Boolean = false) {
        if (!isDeviceOwner() || isKioskPausedForAdmin()) return

        setHomeCageAsPersistentHome()

        val lockTaskPackages = if (lockdownEnabled) {
            (setOf(context.packageName) + KioskPackagePolicy.allowedSystemPackages).toTypedArray()
        } else {
            (
                allowedPackages +
                    context.packageName +
                    KioskPackagePolicy.phonePackages +
                    KioskPackagePolicy.allowedSystemPackages
                ).toTypedArray()
        }
        runCatching {
            devicePolicyManager.setLockTaskPackages(adminComponent, lockTaskPackages)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                devicePolicyManager.setLockTaskFeatures(
                    adminComponent,
                    DevicePolicyManager.LOCK_TASK_FEATURE_NONE
                )
            }
        }
        runCatching {
            devicePolicyManager.setStatusBarDisabled(adminComponent, true)
        }
        runCatching {
            devicePolicyManager.setKeyguardDisabled(adminComponent, true)
        }
    }

    /**
     * Reconciles the packages suspended by Homey with the current limits.
     * A null target means usage data is temporarily unavailable, so keep the
     * previously suspended packages rather than accidentally unlocking them.
     */
    fun updateAllowedAppsSuspension(
        allowedPackages: Set<String>,
        packagesToSuspend: Set<String>?
    ): List<String> {
        if (!isDeviceOwner()) return emptyList()

        val state = context.getSharedPreferences("homey_suspended_apps", Context.MODE_PRIVATE)
        val previouslySuspended = state.getStringSet("packages", emptySet()).orEmpty()
        val allowed = allowedPackages
            .filter { it.isNotBlank() && it != context.packageName }
            .toSet()
        val desired = (packagesToSuspend ?: previouslySuspended).intersect(allowed)

        // Reconcile against Android on every check, not only against our saved state.
        // This repairs drift if a package was manually unsuspended outside Homey.
        val toUnsuspend = (allowed - desired).toTypedArray()
        val toSuspend = desired.toTypedArray()

        Log.d(
            TAG,
            "Reconcile: allowed=" + allowed + ", previous=" + previouslySuspended +
                ", target=" + desired + ", suspend=" + toSuspend.toList() +
                ", unsuspend=" + toUnsuspend.toList()
        )

        val failedToUnsuspend = if (toUnsuspend.isNotEmpty()) {
            runCatching {
                devicePolicyManager.setPackagesSuspended(adminComponent, toUnsuspend, false).toSet()
            }.onFailure {
                Log.e(TAG, "Android threw while unsuspending " + toUnsuspend.toList(), it)
            }.getOrElse { toUnsuspend.toSet() }
        } else emptySet()

        val failedToSuspend = if (toSuspend.isNotEmpty()) {
            runCatching {
                devicePolicyManager.setPackagesSuspended(adminComponent, toSuspend, true).toSet()
            }.onFailure {
                Log.e(TAG, "Android threw while suspending " + toSuspend.toList(), it)
            }.getOrElse { toSuspend.toSet() }
        } else emptySet()

        Log.d(
            TAG,
            "Suspension result: failedSuspend=" + failedToSuspend +
                ", failedUnsuspend=" + failedToUnsuspend
        )

        val stillSuspended = (toSuspend.toSet() - failedToSuspend) + failedToUnsuspend
        state.edit().putStringSet("packages", stillSuspended).apply()

        return failedToUnsuspend + failedToSuspend
    }

    fun setAllowedAppsSuspended(allowedPackages: Set<String>, suspended: Boolean): List<String> =
        updateAllowedAppsSuspension(
            allowedPackages,
            if (suspended) allowedPackages else emptySet()
        )

    fun startLockTaskIfReady(activity: Activity) {
        if (!isDeviceOwner() || isKioskPausedForAdmin()) return
        if (!devicePolicyManager.isLockTaskPermitted(context.packageName)) return
        if (activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) return

        runCatching {
            activity.startLockTask()
        }.onFailure {
            Toast.makeText(activity, R.string.toast_kiosk_enable_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun pauseKioskForAdmin(activity: Activity) {
        if (!isDeviceOwner()) return
        context.getSharedPreferences("homey_kiosk_state", Context.MODE_PRIVATE)
            .edit().putBoolean("paused_for_admin", true).commit()
        runCatching { devicePolicyManager.setStatusBarDisabled(adminComponent, false) }
        runCatching { devicePolicyManager.setKeyguardDisabled(adminComponent, false) }
        runCatching { devicePolicyManager.clearPackagePersistentPreferredActivities(adminComponent, context.packageName) }
        runCatching { activity.stopLockTask() }
    }

    fun resumeKioskForAdmin(activity: Activity, allowedPackages: Set<String>, lockdownEnabled: Boolean) {
        if (!isDeviceOwner()) return
        context.getSharedPreferences("homey_kiosk_state", Context.MODE_PRIVATE)
            .edit().putBoolean("paused_for_admin", false).commit()
        applyDeviceOwnerPolicies(allowedPackages, lockdownEnabled)
        startLockTaskIfReady(activity)
    }

    fun clearDeviceOwnerForRemoval(activity: Activity): Boolean {
        pauseKioskForAdmin(activity)
        if (!isDeviceOwner()) {
            if (isDeviceAdminActive()) {
                runCatching { devicePolicyManager.removeActiveAdmin(adminComponent) }
            }
            return !isDeviceAdminActive()
        }

        runCatching { devicePolicyManager.setLockTaskPackages(adminComponent, emptyArray<String>()) }
        clearPersistentHome()
        if (isDeviceAdminActive()) {
            runCatching { devicePolicyManager.removeActiveAdmin(adminComponent) }
        }
        return runCatching {
            @Suppress("DEPRECATION")
            devicePolicyManager.clearDeviceOwnerApp(context.packageName)
        }.onFailure {
            Toast.makeText(activity, R.string.toast_clear_device_owner_failed, Toast.LENGTH_LONG).show()
        }.isSuccess
    }

    private fun setHomeCageAsPersistentHome() {
        val homeFilter = IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val homeComponent = ComponentName(context, com.homecage.kiosk.MainActivity::class.java)

        runCatching {
            devicePolicyManager.addPersistentPreferredActivity(
                adminComponent,
                homeFilter,
                homeComponent
            )
        }
    }

    private fun clearPersistentHome() {
        runCatching {
            devicePolicyManager.clearPackagePersistentPreferredActivities(
                adminComponent,
                context.packageName
            )
        }
    }
}
