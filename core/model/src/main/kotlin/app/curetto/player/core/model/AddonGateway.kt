package app.curetto.player.core.model

import app.curetto.addon.api.AddonActionResponse
import app.curetto.addon.api.AddonDescriptor
import app.curetto.addon.api.AddonStatus
import kotlinx.coroutines.flow.StateFlow

/** An add-on installed in a provider package as observed by the host. */
data class InstalledAddon(
    val packageName: String,
    val addonId: String,
    val isForceStopped: Boolean = false,
    val isAvailable: Boolean = true,
    val descriptor: AddonDescriptor,
    val status: AddonStatus? = null
)

/** Outcome of asking the host to start an add-on's foreground service. */
sealed interface AddonStartResult {
    data object Started : AddonStartResult

    data class Failed(
        val reason: AddonStartFailureReason,
        val detail: String? = null
    ) : AddonStartResult
}

/** Why the host refused to start an add-on's foreground service. */
enum class AddonStartFailureReason {
    NOT_ALLOWED_IN_BACKGROUND,
    PERMISSION_DENIED,
    INVALID_STATE,
    UNKNOWN
}

/** Host-side boundary for discovering and driving add-ons. */
interface AddonGateway {
    val addons: StateFlow<List<InstalledAddon>>

    suspend fun refreshAddons()

    suspend fun getStatus(packageName: String, addonId: String): Result<AddonStatus>

    suspend fun performAction(
        packageName: String,
        addonId: String,
        actionId: String,
        input: String? = null
    ): Result<AddonActionResponse>

    suspend fun stopAddon(packageName: String, addonId: String): Result<Unit>

    fun startAddonService(
        packageName: String,
        serviceClassName: String,
        localeTag: String? = null
    ): AddonStartResult
}
