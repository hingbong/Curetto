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

    @Test
    fun ttmlWithLeadingComment_isDetectedAsTtml() {
        val raw = "<!-- comment --><tt><body><p begin=\"0s\">Line</p></body></tt>"
        val preview = quickInspectRawLyrics(raw, "comment.ttml")

        assertEquals(LyricsFileFormat.TTML, preview.suggestedFormat)
        assertTrue(preview.isTimed)
        assertEquals(1, preview.lineCount)
    }

    @Test
    fun leadingBodyTag_isDetectedAsTtml() {
        val raw = "<body><p begin=\"0s\">Line</p></body>"
        val preview = quickInspectRawLyrics(raw, "body.ttml")

        assertEquals(LyricsFileFormat.TTML, preview.suggestedFormat)
        assertTrue(preview.isTimed)
        assertEquals(1, preview.lineCount)
    }

    @Test
    fun leadingDivTag_isDetectedAsTtml() {
        val raw = "<div><p begin=\"0s\">Line</p></div>"
        val preview = quickInspectRawLyrics(raw, "div.ttml")

        assertEquals(LyricsFileFormat.TTML, preview.suggestedFormat)
        assertTrue(preview.isTimed)
        assertEquals(1, preview.lineCount)
    }

    @Test
    fun lrcSingleDigitSeconds_areDetectedAsTimed() {
        val raw = "[0:5.00]Hello\n[1:2:3.4]World"
        val preview = quickInspectRawLyrics(raw, "single.lrc")

        assertEquals(LyricsFileFormat.LRC, preview.suggestedFormat)
        assertTrue(preview.isTimed)
        assertEquals(2, preview.lineCount)
    }

    @Test
    fun plainTextContainingTtTagInMiddle_isNotMisclassifiedAsTtml() {
        val raw = "Press <tt> to continue"
        val preview = quickInspectRawLyrics(raw, "note.txt")

        assertEquals(LyricsFileFormat.LRC, preview.suggestedFormat)
        assertFalse(preview.isTimed)
        assertEquals(1, preview.lineCount)
    }

    @Test
    fun ttmlBeginOnlyInCommentOrText_isNotDetectedAsTimed() {
        val commentOnly = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tt><!-- begin="0s" --><body><p>Hello</p></body></tt>
        """.trimIndent()
        val textOnly = "<tt><body><p>Please begin=\"0s\" now</p></body></tt>"

        val commentPreview = quickInspectRawLyrics(commentOnly, "comment.ttml")
        val textPreview = quickInspectRawLyrics(textOnly, "text.ttml")

        assertEquals(LyricsFileFormat.TTML, commentPreview.suggestedFormat)
        assertFalse(commentPreview.isTimed)
        assertEquals(LyricsFileFormat.TTML, textPreview.suggestedFormat)
        assertFalse(textPreview.isTimed)
    }

    @Test
    fun ttmlTranslationRoleOnlyInComment_isIgnored() {
        val raw = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tt><!-- role="x-translation" role="x-roman" --><body><p>Hello</p></body></tt>
        """.trimIndent()
        val preview = quickInspectRawLyrics(raw, "comment-role.ttml")

        assertEquals(LyricsFileFormat.TTML, preview.suggestedFormat)
        assertFalse(preview.hasTranslation)
        assertFalse(preview.hasTransliteration)
    }

    @Test
    fun stripXmlComments_stripsSingleMultipleAndMultilineComments() {
        val input = "a<!--one-->b<!--two\nthree-->c<!---->d"
        assertEquals("abcd", stripXmlComments(input))
    }

    @Test
    fun stripXmlComments_leavesUnclosedCommentIntact() {
        val unclosedOnly = "prefix<!-- unclosed comment"
        val afterValid = "a<!--ok-->b<!--unclosed"

        assertEquals(unclosedOnly, stripXmlComments(unclosedOnly))
        assertEquals("ab<!--unclosed", stripXmlComments(afterValid))
    }

    @Test
    fun quickInspectRawLyrics_handlesLargeMalformedInputsQuickly() {
        val repeatedUnclosedComments = "<!--".repeat(25_000)
        val repeatedOpenAngles = "<".repeat(100_000)
        val combined = "<?xml version=\"1.0\"?>$repeatedOpenAngles$repeatedUnclosedComments"

        val startNs = System.nanoTime()
        val commentPreview = quickInspectRawLyrics(repeatedUnclosedComments, "bad-comment.ttml")
        val anglePreview = quickInspectRawLyrics(combined, "bad-angles.ttml")
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        assertEquals(LyricsFileFormat.TTML, commentPreview.suggestedFormat)
        assertFalse(commentPreview.isTimed)
        assertEquals(LyricsFileFormat.TTML, anglePreview.suggestedFormat)
        assertFalse(anglePreview.isTimed)
        assertTrue(
            "Expected inspection to finish in under 2000ms, took ${elapsedMs}ms",
            elapsedMs < 2_000L
        )
    }
}
