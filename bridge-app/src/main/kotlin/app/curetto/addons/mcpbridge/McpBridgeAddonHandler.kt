package app.curetto.addons.mcpbridge

import android.content.Context
import android.os.SystemClock
import app.curetto.addon.api.AddonActionResponse
import app.curetto.addon.api.AddonCodec
import app.curetto.addon.api.AddonContract
import app.curetto.addon.api.AddonDescriptor
import app.curetto.addon.api.AddonStatus
import app.curetto.addon.api.ShowMessage
import app.curetto.addon.api.StartAddonForegroundService
import app.curetto.addons.BuildConfig
import app.curetto.addons.R
import app.curetto.addons.mcpbridge.data.BridgePreferences
import app.curetto.addons.mcpbridge.data.McpLogBus
import app.curetto.addons.mcpbridge.service.BridgeMcpService
import app.curetto.addons.mcpbridge.service.BridgeRuntime
import app.curetto.addons.runtime.AddonHandler
import app.curetto.addons.runtime.AddonLocaleHelper
import app.curetto.addons.runtime.AddonRuntimeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Headless add-on handler for the local Open Minis MCP bridge. */
class McpBridgeAddonHandler : AddonHandler {
    override val addonId: String = ADDON_ID
    private val healthCacheLock = Any()
    private var cachedHealth: CachedHealth? = null
    private var healthCacheGeneration: Long = 0L

    override fun describe(context: Context, localeTag: String?): AddonDescriptor {
        val localizedContext = AddonLocaleHelper.localizedContext(context, localeTag)
        return AddonDescriptor(
            addonId = ADDON_ID,
            apiVersion = AddonContract.ADDON_API_VERSION,
            minHostApiVersion = AddonContract.ADDON_API_VERSION,
            name = localizedContext.getString(R.string.addon_name),
            summary = localizedContext.getString(R.string.addon_summary),
            version = BuildConfig.VERSION_NAME,
            serviceClassName = SERVICE_CLASS_NAME,
            permissionActivityClassName = PERMISSION_ACTIVITY_CLASS_NAME
        )
    }

    override fun status(context: Context, localeTag: String?): AddonStatus {
        val localizedContext = AddonLocaleHelper.localizedContext(context, localeTag)
        val snapshot = runBlocking(Dispatchers.IO) {
            val preferences = BridgePreferences(context)
            StatusSnapshot(
                port = preferences.currentPort(),
                token = preferences.ensureBearerToken(),
                idleTimeoutMinutes = preferences.currentIdleTimeoutMinutes(),
                health = cachedOrFreshHealth(localizedContext, localeTag)
            )
        }
        val port = snapshot.port
        val token = snapshot.token
        val idleTimeout = snapshot.idleTimeoutMinutes
        val serviceState = BridgeRuntime.state.value
        val health = snapshot.health
        val ignoringBattery = isIgnoringBatteryOptimizations(context)
        val notificationsGranted = hasNotificationPermission(context)
        val quotaExhausted = AddonRuntimeState.dataSyncQuotaExhausted.value
        val logs = McpLogBus.entries.value
        val strings = object : BridgeStringProvider {
            override fun get(id: Int, vararg args: Any): String = if (args.isEmpty()) {
                localizedContext.getString(id)
            } else {
                localizedContext.getString(id, *args)
            }
        }
        val schema = BridgeUiSchema.build(
            strings = strings,
            health = health,
            ignoringBatteryOptimization = ignoringBattery,
            notificationsGranted = notificationsGranted,
            quotaExhausted = quotaExhausted,
            isRunning = serviceState.isRunning,
            port = if (serviceState.isRunning) serviceState.port else port,
            error = serviceState.error,
            idleTimeoutMinutes = idleTimeout,
            token = token,
            logs = logs,
            buildShortHash = BuildConfig.GIT_SHORT_HASH,
            buildCommitTime = BuildConfig.GIT_COMMIT_TIME,
            buildTime = BuildConfig.BUILD_TIME
        )
        val statusLabel = if (serviceState.isRunning) {
            localizedContext.getString(R.string.service_running, serviceState.port)
        } else {
            localizedContext.getString(R.string.service_stopped)
        }
        val badgeText = when {
            quotaExhausted -> localizedContext.getString(R.string.quota_badge)
            serviceState.isRunning -> localizedContext.getString(R.string.badge_running)
            else -> localizedContext.getString(R.string.service_stopped)
        }
        return AddonStatus(
            isRunning = serviceState.isRunning,
            statusLabel = statusLabel,
            badgeText = badgeText,
            quotaExhausted = quotaExhausted,
            countdownRemainingMs = serviceState.remainingMs.takeIf { serviceState.isRunning },
            serverElapsedRealtimeMs = SystemClock.elapsedRealtime()
                .takeIf { serviceState.isRunning },
            schema = schema
        )
    }

    override fun performAction(
        context: Context,
        actionId: String,
        input: String?,
        localeTag: String?
    ): AddonActionResponse {
        val localizedContext = AddonLocaleHelper.localizedContext(context, localeTag)
        val value = AddonCodec.decodeSingleValueInput(input)
        return when (actionId) {
            ACTION_REFRESH -> {
                synchronized(healthCacheLock) {
                    cachedHealth = null
                    healthCacheGeneration += 1L
                }
                AddonActionResponse(success = true)
            }
            ACTION_START -> AddonActionResponse(
                success = true,
                effects = listOf(StartAddonForegroundService(SERVICE_CLASS_NAME))
            )
            ACTION_STOP -> {
                stop(context)
                AddonActionResponse(success = true)
            }
            ACTION_SET_PORT -> {
                val port = value?.trim()?.toIntOrNull()
                if (port == null || port !in PORT_MIN..PORT_MAX) {
                    AddonActionResponse(
                        success = false,
                        message = localizedContext.getString(R.string.port_dialog_error)
                    )
                } else {
                    runBlocking(Dispatchers.IO) { BridgePreferences(context).setPort(port) }
                    AddonActionResponse(success = true)
                }
            }
            ACTION_SET_IDLE_TIMEOUT -> {
                val minutes = value?.trim()?.toIntOrNull()
                if (minutes == null || minutes !in BridgePreferences.IDLE_TIMEOUT_OPTIONS) {
                    AddonActionResponse(
                        success = false,
                        message = localizedContext.getString(R.string.idle_timeout_error)
                    )
                } else {
                    runBlocking(Dispatchers.IO) {
                        BridgePreferences(context).setIdleTimeoutMinutes(minutes)
                    }
                    AddonActionResponse(success = true)
                }
            }
            ACTION_RESET_TOKEN -> {
                runBlocking(Dispatchers.IO) { BridgePreferences(context).resetBearerToken() }
                stop(context)
                AddonActionResponse(
                    success = true,
                    effects = listOf(
                        ShowMessage(localizedContext.getString(R.string.token_reset_toast))
                    )
                )
            }
            ACTION_CLEAR_LOGS -> {
                McpLogBus.clear()
                AddonActionResponse(success = true)
            }
            else -> AddonActionResponse(
                success = false,
                message = localizedContext.getString(R.string.action_unknown)
            )
        }
    }

    override fun stop(context: Context) {
        BridgeMcpService.stop(context)
    }

    private fun cachedOrFreshHealth(localizedContext: Context, localeTag: String?): BridgeHealth {
        val now = SystemClock.elapsedRealtime()
        var startGeneration = 0L
        synchronized(healthCacheLock) {
            val cached = cachedHealth
            if (cached != null &&
                cached.localeTag == localeTag &&
                now - cached.checkedAtMs in 0..HEALTH_CACHE_TTL_MS
            ) {
                return cached.health
            }
            startGeneration = healthCacheGeneration
        }
        val health = checkHealth(localizedContext, localeTag)
        synchronized(healthCacheLock) {
            if (healthCacheGeneration == startGeneration) {
                cachedHealth = CachedHealth(
                    localeTag = localeTag,
                    health = health,
                    checkedAtMs = SystemClock.elapsedRealtime()
                )
            }
        }
        return health
    }

    private data class CachedHealth(
        val localeTag: String?,
        val health: BridgeHealth,
        val checkedAtMs: Long
    )

    private data class StatusSnapshot(
        val port: Int,
        val token: String,
        val idleTimeoutMinutes: Int,
        val health: BridgeHealth
    )

    companion object {
        private const val HEALTH_CACHE_TTL_MS = 3_000L
        const val ADDON_ID = "mcp_bridge"
        const val SERVICE_CLASS_NAME = "app.curetto.addons.mcpbridge.service.BridgeMcpService"
        const val PERMISSION_ACTIVITY_CLASS_NAME =
            "app.curetto.addons.runtime.AddonPermissionActivity"
        const val ACTION_REFRESH = "refresh"
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_SET_PORT = "set_port"
        const val ACTION_SET_IDLE_TIMEOUT = "set_idle_timeout"
        const val ACTION_RESET_TOKEN = "reset_token"
        const val ACTION_CLEAR_LOGS = "clear_logs"
    }
}
