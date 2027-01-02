package app.curetto.player.core.designsystem.component.lyrics

import app.curetto.player.core.model.LyricsFileFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsQuickInspectTest {
    @Test
    fun plainText_isDetectedAsUntimedLrcWithAccurateLineCount() {
        val raw = "First line\n\nSecond line\n   \nThird line"
        val preview = quickInspectRawLyrics(raw, "song.txt")

        assertEquals(LyricsFileFormat.LRC, preview.suggestedFormat)
        assertFalse(preview.isTimed)
        assertEquals(3, preview.lineCount)
        assertFalse(preview.hasTranslation)
        assertFalse(preview.hasTransliteration)
    }

    @Test
    fun lrcTimestamps_supportMinutesHoursAndHundredMinuteFormats() {
        val raw = """
            [00:01.00]Line one
            [100:02.50]Line two
            [01:02:03.45]Line three
        """.trimIndent()
        val preview = quickInspectRawLyrics(raw, "song.lrc")

        assertEquals(LyricsFileFormat.LRC, preview.suggestedFormat)
        assertTrue(preview.isTimed)
        assertEquals(3, preview.lineCount)
    }

    @Test
    fun lrcMetadataAndEmptyTimestampLines_areExcludedFromLineCount() {
        val raw = listOf(
            "[ti:Track Title]",
            "[ar:Artist Name]",
            "[offset:0]",
            "[#:Comment]",
            "[00:05.00]",
            "[00:06.00][00:07.50]   ",
            "[00:10.00]Actual lyric"
        ).joinToString("\n")
        val preview = quickInspectRawLyrics(raw, "song.lrc")

        assertEquals(LyricsFileFormat.LRC, preview.suggestedFormat)
        assertTrue(preview.isTimed)
        assertEquals(1, preview.lineCount)
    }

    @Test
    fun plainTextContainingBodyTag_isNotMisclassifiedAsTtml() {
        val raw = "Remember to wash your <body> and rest"
        val preview = quickInspectRawLyrics(raw, "note.txt")

        assertEquals(LyricsFileFormat.LRC, preview.suggestedFormat)
        assertFalse(preview.isTimed)
        assertEquals(1, preview.lineCount)
    }

    @Test
    fun namespacedTtmlWithTranslationAndRomanization_isDetectedAccurately() {
        val raw = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tt:tt xmlns:tt="http://www.w3.org/ns/ttml">
              <tt:head>
                <tt:metadata>
                  <tt:translation role="x-translation" />
                  <tt:roman role="x-roman" />
                </tt:metadata>
              </tt:head>
              <tt:body>
                <tt:div>
                  <tt:p begin="0s" end="2s">Hello</tt:p>
                  <tt:p begin="2s" end="4s">World</tt:p>
                </tt:div>
              </tt:body>
            </tt:tt>
        """.trimIndent()
        val preview = quickInspectRawLyrics(raw, "song.ttml")

        assertEquals(LyricsFileFormat.TTML, preview.suggestedFormat)
        assertTrue(preview.isTimed)
        assertEquals(2, preview.lineCount)
        assertTrue(preview.hasTranslation)
        assertTrue(preview.hasTransliteration)
    }

    @Test
    fun utf8Bom_isStrippedBeforeFormatDetection() {
        val raw = "\uFEFF  <tt:tt><tt:body><tt:p begin='0s'>Line</tt:p></tt:body></tt:tt>"
        val preview = quickInspectRawLyrics(raw, "bom.ttml")

        assertEquals(LyricsFileFormat.TTML, preview.suggestedFormat)
        assertTrue(preview.isTimed)
        assertEquals(1, preview.lineCount)
    }
}
