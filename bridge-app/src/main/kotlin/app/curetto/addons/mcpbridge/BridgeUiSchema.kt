package app.curetto.addons.mcpbridge

import app.curetto.addon.api.ActionButton
import app.curetto.addon.api.AddonCardSection
import app.curetto.addon.api.AddonLogItem
import app.curetto.addon.api.AddonTone
import app.curetto.addon.api.AddonUiElement
import app.curetto.addon.api.AddonUiSchema
import app.curetto.addon.api.Banner
import app.curetto.addon.api.ChoiceChipOption
import app.curetto.addon.api.ChoiceChips
import app.curetto.addon.api.ConfirmDialog
import app.curetto.addon.api.CopyToClipboard
import app.curetto.addon.api.CopyableField
import app.curetto.addon.api.FooterLines
import app.curetto.addon.api.LaunchAddonPermissionActivity
import app.curetto.addon.api.LogList
import app.curetto.addon.api.OpenNotificationSettings
import app.curetto.addon.api.StartAddonForegroundService
import app.curetto.addon.api.StatusRow
import app.curetto.addon.api.TextInputDialog
import app.curetto.addons.R
import app.curetto.addons.mcpbridge.data.BridgeLogEntry
import app.curetto.addons.mcpbridge.data.BridgePreferences

/** String lookup abstraction so the schema builder can be unit-tested on the JVM. */
internal interface BridgeStringProvider {
    fun get(id: Int, vararg args: Any): String
}

/** Builds the declarative host-rendered UI schema for the MCP Bridge add-on. */
internal object BridgeUiSchema {
    fun build(
        strings: BridgeStringProvider,
        health: BridgeHealth,
        ignoringBatteryOptimization: Boolean,
        notificationsGranted: Boolean,
        quotaExhausted: Boolean,
        isRunning: Boolean,
        port: Int,
        error: String?,
        idleTimeoutMinutes: Int,
        token: String,
        logs: List<BridgeLogEntry>,
        buildShortHash: String,
        buildCommitTime: String,
        buildTime: String
    ): AddonUiSchema {
        val healthElements = buildHealthElements(
            strings = strings,
            health = health,
            ignoringBatteryOptimization = ignoringBatteryOptimization
        )
        val permissionElements = buildPermissionElements(
            strings = strings,
            notificationsGranted = notificationsGranted,
            quotaExhausted = quotaExhausted
        )
        val serviceElements = buildServiceElements(
            strings = strings,
            isRunning = isRunning,
            port = port,
            error = error,
            idleTimeoutMinutes = idleTimeoutMinutes
        )
        val quickSetupElements = buildQuickSetupElements(
            strings = strings,
            port = port,
            token = token
        )
        val logItems = logs.map { entry ->
            AddonLogItem(
                id = entry.id,
                timestampMs = entry.timestampMs,
                title = entry.toolName,
                summary = entry.summary,
                isError = entry.isError,
                badgeText = entry.updatedCount?.let { count ->
                    strings.get(R.string.log_updated_count, count)
                }
            )
        }
        val logsCard = AddonCardSection(
            title = strings.get(R.string.logs_title),
            elements = listOf(
                LogList(
                    entries = logItems,
                    emptyText = strings.get(R.string.logs_empty),
                    clearLabel = if (logs.isNotEmpty()) {
                        strings.get(R.string.logs_clear)
                    } else {
                        null
                    },
                    clearActionId = if (logs.isNotEmpty()) {
                        McpBridgeAddonHandler.ACTION_CLEAR_LOGS
                    } else {
                        null
                    },
                    enabled = true,
                    testTag = "bridge_logs_list"
                )
            )
        )
        val footerLines = FooterLines(
            lines = listOf(
                strings.get(R.string.bridge_build_commit, buildShortHash),
                strings.get(R.string.bridge_build_commit_time, buildCommitTime),
                strings.get(R.string.bridge_build_time, buildTime)
            )
        )
        return AddonUiSchema(
            sections = listOf(
                AddonCardSection(
                    title = strings.get(R.string.health_title),
                    elements = healthElements
                ),
                AddonCardSection(
                    title = strings.get(R.string.permissions_title),
                    elements = permissionElements
                ),
                AddonCardSection(
                    title = strings.get(R.string.service_title),
                    elements = serviceElements
                ),
                AddonCardSection(
                    title = strings.get(R.string.quick_setup_title),
                    elements = quickSetupElements
                ),
                logsCard,
                footerLines
            )
        )
    }

    private fun buildHealthElements(
        strings: BridgeStringProvider,
        health: BridgeHealth,
        ignoringBatteryOptimization: Boolean
    ): List<AddonUiElement> = buildList {
        when (health) {
            BridgeHealth.Checking -> {
                add(
                    StatusRow(
                        label = "",
                        value = strings.get(R.string.health_checking),
                        tone = AddonTone.NEUTRAL
                    )
                )
            }
            is BridgeHealth.Ok -> {
                add(
                    StatusRow(
                        label = "",
                        value = strings.get(R.string.health_ok, health.version),
                        tone = AddonTone.PRIMARY
                    )
                )
                health.missingSortKeyCount?.let { count ->
                    val ready = count == 0
                    add(
                        StatusRow(
                            label = "",
                            value = if (ready) {
                                strings.get(R.string.health_sort_keys_ready)
                            } else {
                                strings.get(R.string.health_sort_keys_missing, count)
                            },
                            tone = if (ready) AddonTone.SUCCESS else AddonTone.WARNING
                        )
                    )
                }
            }
            is BridgeHealth.Error -> {
                add(
                    StatusRow(
                        label = "",
                        value = health.message,
                        tone = AddonTone.ERROR
                    )
                )
            }
        }
        add(
            ActionButton(
                label = strings.get(R.string.health_refresh),
                actionId = McpBridgeAddonHandler.ACTION_REFRESH,
                primary = false,
                testTag = "bridge_health_refresh_button"
            )
        )
        if (ignoringBatteryOptimization) {
            add(
                StatusRow(
                    label = "",
                    value = strings.get(R.string.battery_unrestricted),
                    tone = AddonTone.PRIMARY
                )
            )
        } else {
            add(
                StatusRow(
                    label = "",
                    value = strings.get(R.string.battery_optimized),
                    tone = AddonTone.WARNING
                )
            )
            add(
                ActionButton(
                    label = strings.get(R.string.battery_disable_button),
                    effect = LaunchAddonPermissionActivity(
                        activityClassName = McpBridgeAddonHandler.PERMISSION_ACTIVITY_CLASS_NAME,
                        requestIgnoreBatteryOptimizations = true
                    ),
                    primary = false,
                    testTag = "bridge_battery_settings_button"
                )
            )
            add(
                Banner(
                    text = strings.get(R.string.battery_associated_launch_note),
                    tone = AddonTone.NEUTRAL
                )
            )
        }
    }

    private fun buildPermissionElements(
        strings: BridgeStringProvider,
        notificationsGranted: Boolean,
        quotaExhausted: Boolean
    ): List<AddonUiElement> = buildList {
        if (!notificationsGranted) {
            add(
                Banner(
                    text = strings.get(R.string.notification_permission_banner),
                    tone = AddonTone.WARNING,
                    actionLabel = strings.get(R.string.notification_permission_action),
                    effect = LaunchAddonPermissionActivity(
                        activityClassName = McpBridgeAddonHandler.PERMISSION_ACTIVITY_CLASS_NAME,
                        requestNotifications = true
                    ),
                    testTag = "bridge_notification_banner"
                )
            )
            add(
                ActionButton(
                    label = strings.get(R.string.notification_settings_action),
                    effect = OpenNotificationSettings,
                    primary = false,
                    testTag = "bridge_notification_settings_button"
                )
            )
        }
        if (quotaExhausted) {
            add(
                Banner(
                    text = strings.get(R.string.service_error_timeout),
                    tone = AddonTone.ERROR,
                    actionLabel = strings.get(R.string.quota_reset_action),
                    effect = LaunchAddonPermissionActivity(
                        activityClassName = McpBridgeAddonHandler.PERMISSION_ACTIVITY_CLASS_NAME,
                        resetQuota = true
                    ),
                    testTag = "bridge_quota_banner"
                )
            )
        }
        if (notificationsGranted && !quotaExhausted) {
            add(
                StatusRow(
                    label = "",
                    value = strings.get(R.string.notifications_granted_label),
                    tone = AddonTone.SUCCESS
                )
            )
        }
    }

    private fun buildServiceElements(
        strings: BridgeStringProvider,
        isRunning: Boolean,
        port: Int,
        error: String?,
        idleTimeoutMinutes: Int
    ): List<AddonUiElement> = buildList {
        add(
            StatusRow(
                label = strings.get(R.string.service_title),
                value = if (isRunning) {
                    strings.get(R.string.service_running, port)
                } else {
                    strings.get(R.string.service_stopped)
                },
                tone = if (isRunning) AddonTone.PRIMARY else AddonTone.NEUTRAL
            )
        )
        if (error != null) {
            add(
                Banner(
                    text = strings.get(R.string.service_start_failure, error),
                    tone = AddonTone.ERROR
                )
            )
        }
        add(
            ActionButton(
                label = strings.get(
                    if (isRunning) {
                        R.string.service_stop_button
                    } else {
                        R.string.service_start_button
                    }
                ),
                actionId = if (isRunning) McpBridgeAddonHandler.ACTION_STOP else null,
                effect = if (isRunning) {
                    null
                } else {
                    StartAddonForegroundService(McpBridgeAddonHandler.SERVICE_CLASS_NAME)
                },
                primary = true,
                testTag = "bridge_service_toggle_button"
            )
        )
        add(
            TextInputDialog(
                triggerLabel = strings.get(R.string.service_edit_port),
                actionId = McpBridgeAddonHandler.ACTION_SET_PORT,
                title = strings.get(R.string.port_dialog_title),
                message = strings.get(R.string.port_dialog_range),
                fieldLabel = strings.get(R.string.port_dialog_label),
                initialValue = port.toString(),
                confirmLabel = strings.get(R.string.port_dialog_save),
                dismissLabel = strings.get(R.string.port_dialog_cancel),
                errorMessage = strings.get(R.string.port_dialog_error),
                numeric = true,
                minValue = PORT_MIN,
                maxValue = PORT_MAX,
                enabled = !isRunning,
                testTag = "bridge_edit_port_button"
            )
        )
        add(
            ChoiceChips(
                label = strings.get(R.string.service_idle_timeout_label),
                options = BridgePreferences.IDLE_TIMEOUT_OPTIONS.map { minutes ->
                    ChoiceChipOption(
                        id = minutes.toString(),
                        label = strings.get(R.string.service_idle_minutes, minutes),
                        testTag = "bridge_idle_timeout_${minutes}_chip"
                    )
                },
                selectedId = idleTimeoutMinutes.toString(),
                actionId = McpBridgeAddonHandler.ACTION_SET_IDLE_TIMEOUT,
                enabled = !isRunning,
                testTag = "bridge_idle_timeout_chips"
            )
        )
        add(
            Banner(
                text = strings.get(R.string.service_description, port, idleTimeoutMinutes),
                tone = AddonTone.NEUTRAL
            )
        )
    }

    private fun buildQuickSetupElements(
        strings: BridgeStringProvider,
        port: Int,
        token: String
    ): List<AddonUiElement> = buildList {
        val tokenConfigured = token.isNotEmpty()
        val generatingLabel = strings.get(R.string.token_generating)
        add(
            CopyableField(
                label = strings.get(R.string.clipboard_label_mcp_url),
                value = "http://127.0.0.1:$port/mcp",
                copyLabel = strings.get(R.string.quick_setup_copy_url),
                sensitive = false,
                testTag = "bridge_copy_url_button"
            )
        )
        add(
            CopyableField(
                label = strings.get(R.string.clipboard_label_bearer_token),
                value = token.ifEmpty { generatingLabel },
                copyLabel = strings.get(R.string.quick_setup_copy_token),
                sensitive = true,
                enabled = tokenConfigured,
                testTag = "bridge_copy_token_button"
            )
        )
        add(
            CopyableField(
                label = strings.get(R.string.clipboard_label_config),
                value = if (tokenConfigured) {
                    buildMcpClientConfig(port, token)
                } else {
                    generatingLabel
                },
                copyLabel = strings.get(R.string.quick_setup_copy_config),
                sensitive = true,
                enabled = tokenConfigured,
                testTag = "bridge_copy_config_button"
            )
        )
        add(
            ConfirmDialog(
                triggerLabel = strings.get(R.string.quick_setup_reset_token),
                actionId = McpBridgeAddonHandler.ACTION_RESET_TOKEN,
                title = strings.get(R.string.reset_token_confirm_title),
                message = strings.get(R.string.reset_token_confirm_message),
                confirmLabel = strings.get(R.string.quick_setup_reset_token),
                dismissLabel = strings.get(R.string.port_dialog_cancel),
                destructive = true,
                testTag = "bridge_reset_token_button"
            )
        )
        add(
            ActionButton(
                label = strings.get(R.string.quick_setup_copy_prompt),
                effect = CopyToClipboard(
                    label = strings.get(R.string.clipboard_label_prompt),
                    text = buildSortKeyPrompt(),
                    sensitive = false
                ),
                primary = false,
                testTag = "bridge_copy_prompt_button"
            )
        )
        add(
            Banner(
                text = strings.get(R.string.quick_setup_config_description),
                tone = AddonTone.NEUTRAL
            )
        )
    }
}
