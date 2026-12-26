package app.curetto.player.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackDetailLyricsTest {
    @Test
    fun mapsSupportedEmbeddedLyricsFormats() {
        assertEquals("ID3 USLT", embeddedLyricsFormatLabel("mp3"))
        assertEquals("ID3 USLT", embeddedLyricsFormatLabel(" WAV "))
        assertEquals("Vorbis Comment", embeddedLyricsFormatLabel("flac"))
    }

    @Test
    fun returnsNullForFormatsWithoutEmbeddedLyricsReader() {
        assertNull(embeddedLyricsFormatLabel("M4A"))
        assertNull(embeddedLyricsFormatLabel("OGG"))
        assertNull(embeddedLyricsFormatLabel(""))
    }
}
