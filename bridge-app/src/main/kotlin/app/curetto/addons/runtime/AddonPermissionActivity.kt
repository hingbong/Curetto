package app.curetto.addons.runtime

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import app.curetto.addon.api.AddonContract
import app.curetto.addons.R

/**
 * Transparent helper activity requested by the host to prompt for the notification permission,
 * request battery-optimization exemption, and/or acknowledge that the dataSync
 * foreground-service quota has been reset.
 */
class AddonPermissionActivity : Activity() {
    private var resetQuota = false
    private var requestIgnoreBatteryOptimizations = false
    private var localizedContext: Context? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val requestNotifications = intent.getBooleanExtra(
            AddonContract.EXTRA_REQUEST_NOTIFICATIONS,
            false
        )
        resetQuota = intent.getBooleanExtra(AddonContract.EXTRA_RESET_QUOTA, false)
        requestIgnoreBatteryOptimizations = intent.getBooleanExtra(
            AddonContract.EXTRA_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            false
        )
        val requestedLocale = intent.getStringExtra(AddonContract.EXTRA_LOCALE_TAG)
            ?.takeIf { it.isNotBlank() }
        if (requestedLocale != null) {
            AddonHostPreferences.updateHostLocaleTagAsync(applicationContext, requestedLocale)
        }
        val effectiveLocaleTag = requestedLocale ?: AddonHostPreferences.cachedHostLocaleTag()
        localizedContext = AddonLocaleHelper.localizedContext(this, effectiveLocaleTag)
        val needsNotificationPermission = requestNotifications &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsNotificationPermission) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_CODE_POST_NOTIFICATIONS
            )
        } else {
            proceedAfterNotifications()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_POST_NOTIFICATIONS) {
            proceedAfterNotifications()
        }
    }

    private fun proceedAfterNotifications() {
        if (!resetQuota) {
            proceedAfterQuota()
            return
        }
        val context = localizedContext ?: this
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(context.getString(R.string.quota_reset_title))
            .setMessage(context.getString(R.string.quota_reset_message))
            .setPositiveButton(context.getString(R.string.quota_reset_confirm)) { _, _ ->
                AddonRuntimeState.clearQuotaExhausted()
                proceedAfterQuota()
            }
            .setOnCancelListener {
                AddonRuntimeState.clearQuotaExhausted()
                proceedAfterQuota()
            }
            .show()
    }

    private fun proceedAfterQuota() {
        if (!requestIgnoreBatteryOptimizations) {
            finish()
            return
        }
        val requestStarted = try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!requestStarted) {
            openAppDetailsFallback()
        }
        finish()
    }

    private fun openAppDetailsFallback() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: ActivityNotFoundException) {
            // No app-details screen is available to fall back to.
        } catch (_: SecurityException) {
            // The current package cannot open the app-details screen.
        }
    }

    companion object {
        private const val REQUEST_CODE_POST_NOTIFICATIONS = 1
    }
}
