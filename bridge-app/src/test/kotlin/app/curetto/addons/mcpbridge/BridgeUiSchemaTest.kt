package app.curetto.addons.mcpbridge

import app.curetto.addon.api.ActionButton
import app.curetto.addon.api.AddonCardSection
import app.curetto.addon.api.AddonTone
import app.curetto.addon.api.AddonUiElement
import app.curetto.addon.api.AddonUiSchema
import app.curetto.addon.api.Banner
import app.curetto.addon.api.ChoiceChips
import app.curetto.addon.api.ConfirmDialog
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeUiSchemaTest {
    @Test
    fun stoppedStateRendersAllCardsAndPendingPermissions() {
        val strings = FakeStrings()
        val schema = BridgeUiSchema.build(
            strings = strings,
            health = BridgeHealth.Ok(version = "1.0.0", missingSortKeyCount = 2),
            ignoringBatteryOptimization = false,
            notificationsGranted = false,
            quotaExhausted = true,
            isRunning = false,
            port = 38420,
            error = null,
            idleTimeoutMinutes = 10,
            token = "secret",
            logs = listOf(
                BridgeLogEntry(
                    id = 7L,
                    timestampMs = 1_700_000_000_000L,
                    toolName = "search_tracks",
                    summary = "Found 1 track",
                    isError = false,
                    updatedCount = 2
                )
            ),
            buildShortHash = "abc1234",
            buildCommitTime = "2026-01-01 00:00:00 UTC",
            buildTime = "2026-01-02 00:00:00 UTC"
        )

        assertEquals(6, schema.sections.size)
        assertEquals(5, schema.sections.filterIsInstance<AddonCardSection>().size)
        assertTrue(schema.sections.last() is FooterLines)
        val cards = schema.sections.filterIsInstance<AddonCardSection>()
        assertNotNull(cards.firstOrNull { it.containsTag("bridge_service_toggle_button") })
        assertNotNull(cards.firstOrNull { it.containsTag("bridge_copy_url_button") })
        assertNotNull(cards.firstOrNull { it.containsTag("bridge_logs_list") })

        val elements = schema.allElements()
        val statusRows = elements.filterIsInstance<StatusRow>()
        assertTrue(
            statusRows.any { row ->
                row.value == strings.get(R.string.health_ok, "1.0.0") &&
                    row.tone == AddonTone.PRIMARY
            }
        )
        assertTrue(
            statusRows.any { row ->
                row.value == strings.get(R.string.health_sort_keys_missing, 2) &&
                    row.tone == AddonTone.WARNING
            }
        )
        assertTrue(
            statusRows.any { row ->
                row.value == strings.get(R.string.battery_optimized) &&
                    row.tone == AddonTone.WARNING
            }
        )
        val batteryButton = elements.filterIsInstance<ActionButton>()
            .single { it.testTag == "bridge_battery_settings_button" }
        assertEquals(
            LaunchAddonPermissionActivity(
                activityClassName = McpBridgeAddonHandler.PERMISSION_ACTIVITY_CLASS_NAME,
                requestIgnoreBatteryOptimizations = true
            ),
            batteryButton.effect
        )
        assertFalse(batteryButton.primary)

        val copyFields = elements.filterIsInstance<CopyableField>()
        assertEquals(3, copyFields.size)
        val urlField = copyFields.single { it.testTag == "bridge_copy_url_button" }
        assertEquals("http://127.0.0.1:38420/mcp", urlField.value)
        assertFalse(urlField.sensitive)
        assertEquals(strings.get(R.string.quick_setup_copy_url), urlField.copyLabel)
        val tokenField = copyFields.single { it.testTag == "bridge_copy_token_button" }
        assertTrue(tokenField.sensitive)
        assertEquals("secret", tokenField.value)
        val configField = copyFields.single { it.testTag == "bridge_copy_config_button" }
        assertTrue(configField.sensitive)
        assertEquals(buildMcpClientConfig(38420, "secret"), configField.value)

        val toggle = elements.filterIsInstance<ActionButton>()
            .single { it.testTag == "bridge_service_toggle_button" }
        assertNull(toggle.actionId)
        assertEquals(
            StartAddonForegroundService(McpBridgeAddonHandler.SERVICE_CLASS_NAME),
            toggle.effect
        )

        val portDialog = elements.filterIsInstance<TextInputDialog>()
            .single { it.testTag == "bridge_edit_port_button" }
        assertEquals(McpBridgeAddonHandler.ACTION_SET_PORT, portDialog.actionId)
        assertTrue(portDialog.numeric)
        assertEquals(1024, portDialog.minValue)
        assertEquals(65535, portDialog.maxValue)
        assertEquals("38420", portDialog.initialValue)
        assertTrue(portDialog.enabled)

        val chips = elements.filterIsInstance<ChoiceChips>()
            .single { it.testTag == "bridge_idle_timeout_chips" }
        assertEquals(listOf("10", "30", "60"), chips.options.map { it.id })
        assertEquals("10", chips.selectedId)
        assertEquals(McpBridgeAddonHandler.ACTION_SET_IDLE_TIMEOUT, chips.actionId)
        assertTrue(chips.enabled)

        val quotaBanner = elements.filterIsInstance<Banner>()
            .single { it.testTag == "bridge_quota_banner" }
        assertEquals(
            LaunchAddonPermissionActivity(
                activityClassName = McpBridgeAddonHandler.PERMISSION_ACTIVITY_CLASS_NAME,
                resetQuota = true
            ),
            quotaBanner.effect
        )
        val notificationBanner = elements.filterIsInstance<Banner>()
            .single { it.testTag == "bridge_notification_banner" }
        assertEquals(
            LaunchAddonPermissionActivity(
                activityClassName = McpBridgeAddonHandler.PERMISSION_ACTIVITY_CLASS_NAME,
                requestNotifications = true
            ),
            notificationBanner.effect
        )
        val notificationSettingsButton = elements.filterIsInstance<ActionButton>()
            .single { it.testTag == "bridge_notification_settings_button" }
        assertEquals(OpenNotificationSettings, notificationSettingsButton.effect)
        assertFalse(notificationSettingsButton.primary)

        val logList = elements.filterIsInstance<LogList>()
            .single { it.testTag == "bridge_logs_list" }
        assertEquals(1, logList.entries.size)
        val logEntry = logList.entries.single()
        assertEquals("search_tracks", logEntry.title)
        assertEquals("Found 1 track", logEntry.summary)
        assertEquals(strings.get(R.string.log_updated_count, 2), logEntry.badgeText)
        assertEquals(McpBridgeAddonHandler.ACTION_CLEAR_LOGS, logList.clearActionId)
        assertNotNull(logList.clearLabel)

        val footer = schema.sections.filterIsInstance<FooterLines>().single()
        assertEquals(3, footer.lines.size)
        assertEquals(strings.get(R.string.bridge_build_commit, "abc1234"), footer.lines[0])
    }

    @Test
    fun runningStateExposesStopControlsCountdownAndGrantedPermissions() {
        val strings = FakeStrings()
        val schema = BridgeUiSchema.build(
            strings = strings,
            health = BridgeHealth.Ok(version = "1.0.0", missingSortKeyCount = 0),
            ignoringBatteryOptimization = true,
            notificationsGranted = true,
            quotaExhausted = false,
            isRunning = true,
            port = 40000,
            error = null,
            idleTimeoutMinutes = 30,
            token = "secret",
            logs = emptyList(),
            buildShortHash = "abc1234",
            buildCommitTime = "2026-01-01 00:00:00 UTC",
            buildTime = "2026-01-02 00:00:00 UTC"
        )

        val elements = schema.allElements()
        val toggle = elements.filterIsInstance<ActionButton>()
            .single { it.testTag == "bridge_service_toggle_button" }
        assertEquals(McpBridgeAddonHandler.ACTION_STOP, toggle.actionId)
        assertNull(toggle.effect)

        val portDialog = elements.filterIsInstance<TextInputDialog>()
            .single { it.testTag == "bridge_edit_port_button" }
        assertFalse(portDialog.enabled)
        assertEquals("40000", portDialog.initialValue)

        val chips = elements.filterIsInstance<ChoiceChips>()
            .single { it.testTag == "bridge_idle_timeout_chips" }
        assertFalse(chips.enabled)
        assertEquals("30", chips.selectedId)

        val statusRows = elements.filterIsInstance<StatusRow>()
        assertTrue(
            statusRows.any { row ->
                row.value == strings.get(R.string.notifications_granted_label)
            }
        )
        val banners = elements.filterIsInstance<Banner>()
        assertFalse(banners.any { it.testTag == "bridge_quota_banner" })
        assertFalse(banners.any { it.testTag == "bridge_notification_banner" })

        val logList = elements.filterIsInstance<LogList>()
            .single { it.testTag == "bridge_logs_list" }
        assertTrue(logList.entries.isEmpty())
        assertNull(logList.clearLabel)
        assertNull(logList.clearActionId)
        assertEquals(strings.get(R.string.logs_empty), logList.emptyText)
    }

    @Test
    fun buildMcpClientConfigMatchesExpectedJson() {
        val expected = """{"mcpServers":{"curetto":{"url":"http://127.0.0.1:38420/mcp",""" +
            """"headers":{"Authorization":"Bearer tok"}}}}"""
        assertEquals(expected, buildMcpClientConfig(38420, "tok"))
    }

    private fun expand(element: AddonUiElement): List<AddonUiElement> = when (element) {
        is AddonCardSection -> listOf(element) + element.elements.flatMap { child ->
            expand(child)
        }
        else -> listOf(element)
    }

    private fun AddonUiSchema.allElements(): List<AddonUiElement> =
        sections.flatMap { element -> expand(element) }

    private fun AddonCardSection.containsTag(testTag: String): Boolean =
        elements.flatMap { element -> expand(element) }.any { child ->
            testTagOf(child) == testTag
        }

    private fun testTagOf(element: AddonUiElement): String? = when (element) {
        is ActionButton -> element.testTag
        is AddonCardSection -> element.testTag
        is Banner -> element.testTag
        is ChoiceChips -> element.testTag
        is ConfirmDialog -> element.testTag
        is CopyableField -> element.testTag
        is FooterLines -> element.testTag
        is LogList -> element.testTag
        is StatusRow -> element.testTag
        is TextInputDialog -> element.testTag
    }

    private class FakeStrings : BridgeStringProvider {
        override fun get(id: Int, vararg args: Any): String = if (args.isEmpty()) {
            "str:$id"
        } else {
            "str:$id:${args.joinToString(",")}"
        }
    }
}
