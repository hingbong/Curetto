package app.curetto.addons.runtime

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import app.curetto.addon.api.AddonContract
import app.curetto.addons.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Transparent helper activity requested by the host to prompt for the notification permission
 * and/or acknowledge that the dataSync foreground-service quota has been reset.
 */
class AddonPermissionActivity : Activity() {
    private var resetQuota = false
    private var localizedContext: Context? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val requestNotifications = intent.getBooleanExtra(
            AddonContract.EXTRA_REQUEST_NOTIFICATIONS,
            false
        )
        resetQuota = intent.getBooleanExtra(AddonContract.EXTRA_RESET_QUOTA, false)
        val preferences = AddonHostPreferences(applicationContext)
        val requestedLocale = intent.getStringExtra(AddonContract.EXTRA_LOCALE_TAG)
            ?.takeIf { it.isNotBlank() }
        if (requestedLocale != null) {
            runBlocking(Dispatchers.IO) {
                if (preferences.currentHostLocaleTag() != requestedLocale) {
                    preferences.setHostLocaleTag(requestedLocale)
                }
            }
        }
        val effectiveLocaleTag = requestedLocale ?: runBlocking(Dispatchers.IO) {
            preferences.currentHostLocaleTag()
        }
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
            finish()
            return
        }
        val context = localizedContext ?: this
        AlertDialog.Builder(this)
            .setTitle(context.getString(R.string.quota_reset_title))
            .setMessage(context.getString(R.string.quota_reset_message))
            .setPositiveButton(context.getString(R.string.quota_reset_confirm)) { _, _ ->
                AddonRuntimeState.clearQuotaExhausted()
                finish()
            }
            .setOnCancelListener { finish() }
            .show()
    }

    companion object {
        private const val REQUEST_CODE_POST_NOTIFICATIONS = 1
    }
}
