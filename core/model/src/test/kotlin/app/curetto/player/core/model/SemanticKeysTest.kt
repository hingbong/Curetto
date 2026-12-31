package app.curetto.player.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SemanticKeysTest {
    @Test
    fun rejectsUnrepresentableDurations() {
        assertNull(SemanticKeys.durationMs("a|b|-1"))
        assertNull(SemanticKeys.durationMs("a|b|${Long.MAX_VALUE}"))
    }

    @Test
    fun normalizesFullWidthCharactersAndCollapsesWhitespace() {
        assertEquals("abc 123", SemanticKeys.normalizePart("  ＡＢＣ　１２３  "))
        assertEquals("song title", SemanticKeys.normalizePart("Song\t\n  Title"))
        assertEquals("hello world", SemanticKeys.normalizePart("  HELLO   WORLD "))
    }

    @Test
    fun generatesKeysFromTitleFirstArtistAndDuration() {
        assertEquals(
            "song title|first artist|123",
            SemanticKeys.generate(
                title = "  Song　Title ",
                artists = listOf("  First   Artist ", "Second Artist"),
                durationMs = 123_999L
            )
        )
        assertEquals(
            "track||65",
            SemanticKeys.generate(title = "Track", artists = emptyList(), durationMs = 65_000L)
        )
        assertEquals(
            "track|solo|0",
            SemanticKeys.generate(title = "Track", artists = listOf("Solo"), durationMs = -10L)
        )
        assertEquals("song|first", SemanticKeys.baseFromParts("Song", listOf("First", "Second")))
    }

    @Test
    fun parsesBaseDurationAndMilliseconds() {
        assertEquals("title|artist", SemanticKeys.baseKey("title|artist|123"))
        assertEquals("a|b|c", SemanticKeys.baseKey("a|b|c|42"))
        assertEquals(123L, SemanticKeys.durationSec("title|artist|123"))
        assertEquals(123_000L, SemanticKeys.durationMs("title|artist|123"))
    }

    @Test
    fun invalidInputsReturnNull() {
        assertNull(SemanticKeys.baseKey(""))
        assertNull(SemanticKeys.baseKey("without-separator"))
        assertNull(SemanticKeys.baseKey("|123"))
        assertNull(SemanticKeys.durationSec(""))
        assertNull(SemanticKeys.durationSec("title|artist"))
        assertNull(SemanticKeys.durationSec("title|artist|"))
        assertNull(SemanticKeys.durationSec("title|artist|not-a-number"))
        assertNull(SemanticKeys.durationMs("title|artist|not-a-number"))
    }
}
