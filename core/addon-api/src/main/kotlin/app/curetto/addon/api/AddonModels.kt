package app.curetto.addon.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Metadata describing one add-on exposed by a provider package. */
@Serializable
data class AddonDescriptor(
    val addonId: String,
    val apiVersion: Int = AddonContract.ADDON_API_VERSION,
    val minHostApiVersion: Int = AddonContract.ADDON_API_VERSION,
    val name: String = addonId,
    val summary: String = "",
    val version: String = "",
    val serviceClassName: String? = null,
    val permissionActivityClassName: String? = null
)

/** Snapshot of an add-on's runtime state together with its current UI schema. */
@Serializable
data class AddonStatus(
    val isRunning: Boolean = false,
    val statusLabel: String = "",
    val badgeText: String? = null,
    val quotaExhausted: Boolean = false,
    val countdownRemainingMs: Long? = null,
    val serverElapsedRealtimeMs: Long? = null,
    val schema: AddonUiSchema = AddonUiSchema()
)

/** Request payload sent to the provider's `action` method. */
@Serializable
data class AddonActionRequest(val actionId: String, val input: String? = null)

/** Result returned by the provider's `action` method. */
@Serializable
data class AddonActionResponse(
    val success: Boolean = true,
    val message: String? = null,
    val effects: List<AddonEffect> = emptyList()
)

/** A single entry rendered by the host's log list UI element. */
@Serializable
data class AddonLogItem(
    val id: Long,
    val timestampMs: Long,
    val title: String,
    val summary: String,
    val isError: Boolean = false,
    val badgeText: String? = null
)

/**
 * Side effect returned by an add-on action. The host executes effects locally and never
 * forwards them back to the add-on.
 */
@Serializable
sealed class AddonEffect

/** Copies [text] to the clipboard; hosts must mark [sensitive] content appropriately. */
@Serializable
@SerialName("copy_to_clipboard")
data class CopyToClipboard(val label: String, val text: String, val sensitive: Boolean = false) :
    AddonEffect()

/** Asks the host to start a foreground service declared by the add-on. */
@Serializable
@SerialName("start_foreground_service")
data class StartAddonForegroundService(val serviceClassName: String) : AddonEffect()

/** Opens the system app-details screen for the current add-on package. */
@Serializable
@SerialName("open_app_details")
data object OpenAppDetails : AddonEffect()

/** Opens the system battery-optimization settings for the current add-on package. */
@Serializable
@SerialName("open_battery_settings")
data object OpenBatterySettings : AddonEffect()

/** Opens the system notification settings for the current add-on package. */
@Serializable
@SerialName("open_notification_settings")
data object OpenNotificationSettings : AddonEffect()

/**
 * Starts the add-on's transparent permission activity. The host forwards the corresponding
 * flags as [AddonContract.EXTRA_REQUEST_NOTIFICATIONS], [AddonContract.EXTRA_RESET_QUOTA],
 * and [AddonContract.EXTRA_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS].
 */
@Serializable
@SerialName("launch_permission_activity")
data class LaunchAddonPermissionActivity(
    val activityClassName: String,
    val requestNotifications: Boolean = false,
    val resetQuota: Boolean = false,
    val requestIgnoreBatteryOptimizations: Boolean = false
) : AddonEffect()

/** Shows a host message; [isError] selects the error presentation. */
@Serializable
@SerialName("show_message")
data class ShowMessage(val message: String, val isError: Boolean = false) : AddonEffect()
