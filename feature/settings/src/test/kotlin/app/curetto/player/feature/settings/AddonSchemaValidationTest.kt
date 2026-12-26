package app.curetto.player.feature.settings

import app.curetto.player.feature.settings.navigation.AddonDetailKey
import app.curetto.player.feature.settings.navigation.AddonsKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonSchemaValidationTest {
    @Test
    fun validateIntInRangeAcceptsValuesWithinBounds() {
        assertTrue(validateIntInRange("0", 0, 10))
        assertTrue(validateIntInRange("10", 0, 10))
        assertTrue(validateIntInRange(" 5 ", 0, 10))
        assertTrue(validateIntInRange("-3", -5, 5))
        assertTrue(validateIntInRange("5", 5, 5))
    }

    @Test
    fun validateIntInRangeRejectsInvalidInputAndBounds() {
        assertFalse(validateIntInRange("-1", 0, 10))
        assertFalse(validateIntInRange("11", 0, 10))
        assertFalse(validateIntInRange("abc", 0, 10))
        assertFalse(validateIntInRange("1.5", 0, 10))
        assertFalse(validateIntInRange("", 0, 10))
        assertFalse(validateIntInRange("   ", 0, 10))
        assertFalse(validateIntInRange("5", 10, 0))
    }

    @Test
    fun validateNonEmptyRejectsBlankInput() {
        assertFalse(validateNonEmpty(""))
        assertFalse(validateNonEmpty("   "))
        assertTrue(validateNonEmpty("value"))
        assertTrue(validateNonEmpty(" value "))
    }

    @Test
    fun filterNumericInputKeepsSignOnlyWhenAllowed() {
        assertEquals("123", filterNumericInput("1a2 3", allowNegative = false))
        assertEquals("-123", filterNumericInput("-1a2 3", allowNegative = true))
        assertEquals("123", filterNumericInput("-123", allowNegative = false))
        assertEquals("-", filterNumericInput("-", allowNegative = true))
        assertEquals("", filterNumericInput("-", allowNegative = false))
    }

    @Test
    fun isValidRegexChecksCompilation() {
        assertTrue(isValidRegex("^[a-z]+$"))
        assertTrue(isValidRegex("inst|karaoke"))
        assertFalse(isValidRegex("["))
        assertFalse(isValidRegex(""))
        assertFalse(isValidRegex("   "))
    }

    @Test
    fun formatCountdownFormatsMinutesAndSeconds() {
        assertEquals("00:00", formatCountdown(0L))
        assertEquals("00:00", formatCountdown(-1_000L))
        assertEquals("00:59", formatCountdown(59_999L))
        assertEquals("01:05", formatCountdown(65_000L))
        assertEquals("60:00", formatCountdown(3_600_000L))
    }

    @Test
    fun interpolatedRemainingMsHandlesNullsAndElapsedDelta() {
        assertNull(interpolatedRemainingMs(null, 1_000L, 2_000L))
        assertNull(interpolatedRemainingMs(10_000L, null, 2_000L))
        assertNull(interpolatedRemainingMs(null, null, 2_000L))
        assertEquals(
            7_500L,
            interpolatedRemainingMs(10_000L, 1_000L, 3_500L)
        )
        assertEquals(
            0L,
            interpolatedRemainingMs(1_000L, 1_000L, 5_000L)
        )
    }

    @Test
    fun addonNavigationKeysSupportEqualityAndCopy() {
        val key = AddonDetailKey(packageName = "app.curetto.addons", addonId = "mcp_bridge")
        assertEquals(AddonDetailKey("app.curetto.addons", "mcp_bridge"), key)
        assertEquals("other", key.copy(addonId = "other").addonId)
        assertNotEquals(key, key.copy(addonId = "other"))
        assertEquals(AddonsKey, AddonsKey)
    }
}
