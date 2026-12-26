package app.curetto.addon.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonCodecTest {
    @Test
    fun roundTripsDescriptorStatusAndNestedSchema() {
        val descriptor = AddonDescriptor(
            addonId = "sample.addon",
            apiVersion = AddonContract.ADDON_API_VERSION,
            minHostApiVersion = AddonContract.ADDON_API_VERSION,
            name = "Sample Add-on",
            summary = "Exercises the contract",
            version = "1.2.3",
            serviceClassName = "app.curetto.addon.SampleService",
            permissionActivityClassName = "app.curetto.addon.SamplePermissionActivity"
        )
        val encodedDescriptor = AddonCodec.encode(descriptor)
        assertEquals(descriptor, AddonCodec.decode<AddonDescriptor>(encodedDescriptor))

        val descriptors = listOf(descriptor, AddonDescriptor(addonId = "second.addon"))
        val encodedList = AddonCodec.encodeDescriptorList(descriptors)
        assertEquals(descriptors, AddonCodec.decodeDescriptorList(encodedList))

        val request = AddonActionRequest(actionId = "set_mode", input = """{"value":"fast"}""")
        val encodedRequest = AddonCodec.encode(request)
        assertEquals(request, AddonCodec.decode<AddonActionRequest>(encodedRequest))

        val response = AddonActionResponse(
            success = true,
            message = "Updated",
            effects = listOf(
                CopyToClipboard(label = "Mode", text = "fast"),
                ShowMessage(message = "Mode updated")
            )
        )
        val encodedResponse = AddonCodec.encode(response)
        assertEquals(response, AddonCodec.decode<AddonActionResponse>(encodedResponse))

        val status = AddonStatus(
            isRunning = true,
            statusLabel = "Running",
            badgeText = "Active",
            quotaExhausted = false,
            countdownRemainingMs = 15_000L,
            serverElapsedRealtimeMs = 1_234_567L,
            schema = AddonUiSchema(
                sections = listOf(
                    AddonCardSection(
                        title = "Overview",
                        subtitle = "Current state",
                        testTag = "overview_card",
                        elements = listOf(
                            StatusRow(
                                label = "Quota",
                                value = "5 left",
                                tone = AddonTone.SUCCESS,
                                testTag = "quota_row"
                            ),
                            Banner(
                                text = "Quota is low",
                                tone = AddonTone.WARNING,
                                actionLabel = "Reset",
                                actionId = "reset_quota",
                                effect = LaunchAddonPermissionActivity(
                                    activityClassName = "app.curetto.addon.PermissionActivity",
                                    requestNotifications = true,
                                    resetQuota = true,
                                    requestIgnoreBatteryOptimizations = true
                                ),
                                testTag = "quota_banner"
                            ),
                            ChoiceChips(
                                label = "Mode",
                                options = listOf(
                                    ChoiceChipOption(
                                        id = "fast",
                                        label = "Fast",
                                        testTag = "chip_fast"
                                    ),
                                    ChoiceChipOption(id = "slow", label = "Slow")
                                ),
                                selectedId = "fast",
                                actionId = "set_mode",
                                enabled = true,
                                testTag = "mode_chips"
                            ),
                            TextInputDialog(
                                triggerLabel = "Set limit",
                                actionId = "set_limit",
                                title = "Limit",
                                message = "Enter a number",
                                fieldLabel = "Limit",
                                initialValue = "10",
                                confirmLabel = "Save",
                                dismissLabel = "Cancel",
                                errorMessage = "Must be positive",
                                numeric = true,
                                minValue = 1,
                                maxValue = 100,
                                enabled = true,
                                testTag = "limit_dialog"
                            ),
                            ConfirmDialog(
                                triggerLabel = "Clear",
                                actionId = "clear",
                                title = "Clear log?",
                                message = "This cannot be undone",
                                confirmLabel = "Clear",
                                dismissLabel = "Cancel",
                                destructive = true,
                                enabled = true,
                                testTag = "clear_dialog"
                            ),
                            CopyableField(
                                label = "Token",
                                value = "secret-token",
                                copyLabel = "Copy token",
                                sensitive = true,
                                enabled = true,
                                testTag = "token_field"
                            ),
                            LogList(
                                title = "Recent events",
                                entries = listOf(
                                    AddonLogItem(
                                        id = 1L,
                                        timestampMs = 1_700_000_000_000L,
                                        title = "Started",
                                        summary = "Service started",
                                        isError = false,
                                        badgeText = "OK"
                                    )
                                ),
                                emptyText = "No events",
                                clearLabel = "Clear",
                                clearActionId = "clear_log",
                                enabled = true,
                                testTag = "log_list"
                            )
                        )
                    ),
                    FooterLines(
                        lines = listOf("Line one", "Line two"),
                        testTag = "footer"
                    )
                )
            )
        )
        val encodedStatus = AddonCodec.encode(status)
        assertEquals(status, AddonCodec.decode<AddonStatus>(encodedStatus))
    }

    @Test
    fun effectDiscriminatorUsesTypeAndExactSerialNames() {
        assertEffectType(
            effect = CopyToClipboard(label = "Copy", text = "abc", sensitive = true),
            expectedType = "copy_to_clipboard"
        )
        assertEffectType(
            effect = StartAddonForegroundService(
                serviceClassName = "app.curetto.addon.SampleService"
            ),
            expectedType = "start_foreground_service"
        )
        assertEffectType(effect = OpenAppDetails, expectedType = "open_app_details")
        assertEffectType(effect = OpenBatterySettings, expectedType = "open_battery_settings")
        assertEffectType(
            effect = OpenNotificationSettings,
            expectedType = "open_notification_settings"
        )
        assertEffectType(
            effect = LaunchAddonPermissionActivity(
                activityClassName = "app.curetto.addon.PermissionActivity",
                requestNotifications = true,
                resetQuota = true,
                requestIgnoreBatteryOptimizations = true
            ),
            expectedType = "launch_permission_activity"
        )
        assertEffectType(
            effect = ShowMessage(message = "Done", isError = true),
            expectedType = "show_message"
        )
    }

    @Test
    fun decodesEffectsAndUiElementsFromTypeDiscriminator() {
        val messageJson = """{"type":"show_message","message":"Hello","isError":true}"""
        assertEquals(
            ShowMessage(message = "Hello", isError = true),
            AddonCodec.decode<AddonEffect>(messageJson)
        )
        val copyJson = """{"type":"copy_to_clipboard","label":"Copy","text":"abc"}"""
        assertEquals(
            CopyToClipboard(label = "Copy", text = "abc"),
            AddonCodec.decode<AddonEffect>(copyJson)
        )

        val section: AddonUiElement = AddonCardSection(
            title = "Overview",
            elements = listOf(Banner(text = "Notice"))
        )
        val encodedSection = AddonCodec.encode(section)
        val sectionElement = Json.parseToJsonElement(encodedSection).jsonObject
        assertEquals("card_section", sectionElement["type"]?.jsonPrimitive?.content)
        assertEquals(section, AddonCodec.decode<AddonUiElement>(encodedSection))

        val bannerJson = """{"type":"banner","text":"Notice","tone":"INFO"}"""
        assertEquals(
            Banner(text = "Notice", tone = AddonTone.INFO),
            AddonCodec.decode<AddonUiElement>(bannerJson)
        )

        val buttonJson =
            """{"type":"action_button","label":"Go","actionId":"go","primary":false}"""
        assertEquals(
            ActionButton(label = "Go", actionId = "go", primary = false),
            AddonCodec.decode<AddonUiElement>(buttonJson)
        )
    }

    @Test
    fun decodeIgnoresUnknownFieldsOnDescriptorAndStatus() {
        val descriptorJson = """
            {
              "addonId": "sample.addon",
              "name": "Sample",
              "futureField": "ignored"
            }
        """.trimIndent()
        val descriptor = AddonCodec.decode<AddonDescriptor>(descriptorJson)
        assertEquals("sample.addon", descriptor.addonId)
        assertEquals("Sample", descriptor.name)

        val statusJson = """
            {
              "isRunning": true,
              "statusLabel": "Running",
              "unknownSection": {"nested": true}
            }
        """.trimIndent()
        val status = AddonCodec.decode<AddonStatus>(statusJson)
        assertTrue(status.isRunning)
        assertEquals("Running", status.statusLabel)
    }

    @Test
    fun isCompatibleEnforcesHostAndAddonApiVersions() {
        val baseline = AddonDescriptor(addonId = "baseline")
        assertTrue(AddonCodec.isCompatible(hostApiVersion = 1, descriptor = baseline))
        assertTrue(AddonCodec.isCompatible(hostApiVersion = 2, descriptor = baseline))

        val requiresTwo = AddonDescriptor(
            addonId = "requires_two",
            apiVersion = 2,
            minHostApiVersion = 2
        )
        assertFalse(AddonCodec.isCompatible(hostApiVersion = 1, descriptor = requiresTwo))
        assertTrue(AddonCodec.isCompatible(hostApiVersion = 2, descriptor = requiresTwo))

        val zeroMinimum = AddonDescriptor(
            addonId = "zero_minimum",
            apiVersion = 1,
            minHostApiVersion = 0
        )
        assertFalse(AddonCodec.isCompatible(hostApiVersion = 1, descriptor = zeroMinimum))

        val inconsistent = AddonDescriptor(
            addonId = "inconsistent",
            apiVersion = 1,
            minHostApiVersion = 2
        )
        assertFalse(AddonCodec.isCompatible(hostApiVersion = 2, descriptor = inconsistent))
    }

    @Test
    fun singleValueInputRoundTripsAndRejectsInvalidPayloads() {
        val encoded = AddonCodec.encodeSingleValueInput("fast")
        assertEquals("""{"value":"fast"}""", encoded)
        assertEquals("fast", AddonCodec.decodeSingleValueInput(encoded))

        val escaped = AddonCodec.encodeSingleValueInput("a\"b")
        assertEquals("a\"b", AddonCodec.decodeSingleValueInput(escaped))

        assertEquals("", AddonCodec.decodeSingleValueInput("{\"value\":\"\"}"))
        assertEquals("123", AddonCodec.decodeSingleValueInput("""{"value":123}"""))

        assertNull(AddonCodec.decodeSingleValueInput(null))
        assertNull(AddonCodec.decodeSingleValueInput(""))
        assertNull(AddonCodec.decodeSingleValueInput("   "))
        assertNull(AddonCodec.decodeSingleValueInput("not json"))
        assertNull(AddonCodec.decodeSingleValueInput("{"))
        assertNull(AddonCodec.decodeSingleValueInput("[1, 2]"))
        assertNull(AddonCodec.decodeSingleValueInput("\"fast\""))
        assertNull(AddonCodec.decodeSingleValueInput("{}"))
        assertNull(AddonCodec.decodeSingleValueInput("""{"other":"fast"}"""))
        assertNull(AddonCodec.decodeSingleValueInput("""{"value":{"nested":true}}"""))
        assertNull(AddonCodec.decodeSingleValueInput("""{"value":["a"]}"""))
        assertNull(AddonCodec.decodeSingleValueInput("""{"value":null}"""))
    }

    private fun assertEffectType(effect: AddonEffect, expectedType: String) {
        val encoded = AddonCodec.encode(effect)
        val element = Json.parseToJsonElement(encoded).jsonObject
        assertEquals(expectedType, element["type"]?.jsonPrimitive?.content)
        assertEquals(effect, AddonCodec.decode<AddonEffect>(encoded))
    }
}
