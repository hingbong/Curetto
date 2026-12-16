package app.curetto.player.core.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayValidityTest {
    @Test
    fun `long track requires thirty seconds`() {
        assertFalse(PlayValidity.isValidPlayback(29_999L, 180_000L))
        assertTrue(PlayValidity.isValidPlayback(30_000L, 180_000L))
    }

    @Test
    fun `short track uses eighty percent threshold`() {
        assertFalse(PlayValidity.isValidPlayback(15_999L, 20_000L))
        assertTrue(PlayValidity.isValidPlayback(16_000L, 20_000L))
    }

    @Test
    fun `short track max duration boundary`() {
        assertFalse(PlayValidity.isValidPlayback(23_998L, 29_999L))
        assertTrue(PlayValidity.isValidPlayback(23_999L, 29_999L))
    }

    @Test
    fun `thirty second track uses long track rule`() {
        assertFalse(PlayValidity.isValidPlayback(23_999L, 30_000L))
        assertTrue(PlayValidity.isValidPlayback(30_000L, 30_000L))
    }

    @Test
    fun `unknown duration falls back to thirty second rule`() {
        assertFalse(PlayValidity.isValidPlayback(29_999L, 0L))
        assertTrue(PlayValidity.isValidPlayback(30_000L, 0L))
    }

    @Test
    fun `zero or negative listening time never counts`() {
        assertFalse(PlayValidity.isValidPlayback(0L, 1L))
        assertFalse(PlayValidity.isValidPlayback(0L, 180_000L))
        assertFalse(PlayValidity.isValidPlayback(-1L, 180_000L))
        assertTrue(PlayValidity.isValidPlayback(1L, 1L))
    }
}
