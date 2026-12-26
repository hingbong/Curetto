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
        val preferences = BridgePreferences(context)
        val port = runBlocking(Dispatchers.IO) { preferences.currentPort() }
        val token = runBlocking(Dispatchers.IO) { preferences.ensureBearerToken() }
        val idleTimeout = runBlocking(Dispatchers.IO) {
            preferences.currentIdleTimeoutMinutes()
        }
        val serviceState = BridgeRuntime.state.value
        val health = runBlocking { checkHealth(localizedContext, localeTag) }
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
            remainingMs = serviceState.remainingMs,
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
            ACTION_REFRESH -> AddonActionResponse(success = true)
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

    companion object {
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
