package app.curetto.player.core.scanner

import app.curetto.player.core.model.LrcLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {
    @Test
    fun limitsRepeatedTextAndTimestamps() {
        val distinct = (0 until 3000).joinToString("") { "[${it / 60}:${it % 60}]" }
        assertEquals(3000, LrcParser.parse(distinct + "a").size)
        assertTrue(LrcParser.parse(distinct + "a".repeat(1000)).isEmpty())
        val repeated = "[00:01]".repeat(3000) + "a".repeat(1000)
        assertTrue(LrcParser.parse(repeated).isEmpty())
        assertTrue(LrcParser.parse("[00:01]".repeat(21_000) + "a").isEmpty())
    }

    @Test
    fun parsesCentisecondAndMillisecondTimestamps() {
        val text = "[00:01.00]First\n[00:02.50]Second\n[00:03.500]Third"
        val lines = LrcParser.parse(text)
        assertEquals(3, lines.size)
        assertEquals(1000L, lines[0].startTimeMs)
        assertEquals("First", lines[0].primaryText)
        assertEquals(2500L, lines[1].startTimeMs)
        assertEquals(3500L, lines[2].startTimeMs)
        assertNull(lines[0].secondaryText)
    }

    @Test
    fun supportsMultipleTimestampsPerLineAndSorts() {
        val text = "[00:20.00]Chorus\n[00:10.00][00:30.00]Chorus"
        val lines = LrcParser.parse(text)
        assertEquals(3, lines.size)
        assertEquals(listOf(10_000L, 20_000L, 30_000L), lines.map { it.startTimeMs })
        assertEquals(listOf("Chorus", "Chorus", "Chorus"), lines.map { it.primaryText })
    }

    @Test
    fun mergesTranslationWithSameTimestamp() {
        val text = """
            [00:12.00]Original line
            [00:12.00]Translated line
            [00:15.00]Next line
        """.trimIndent()
        val lines = LrcParser.parse(text)
        assertEquals(2, lines.size)
        assertEquals("Original line", lines[0].primaryText)
        assertEquals("Translated line", lines[0].secondaryText)
        assertEquals(12_000L, lines[0].startTimeMs)
        assertNull(lines[1].secondaryText)
    }

    @Test
    fun appliesOffsetTagAndIgnoresMetadata() {
        val earlier = "[ti:Song]\n[ar:Artist]\n[offset:+500]\n[00:01.00]Line"
        val earlierLines = LrcParser.parse(earlier)
        assertEquals(1, earlierLines.size)
        assertEquals(500L, earlierLines[0].startTimeMs)
        assertEquals("Line", earlierLines[0].primaryText)

        val later = "[offset:-500]\n[00:01.00]Line"
        val laterLines = LrcParser.parse(later)
        assertEquals(1, laterLines.size)
        assertEquals(1500L, laterLines[0].startTimeMs)

        val clampedZero = "[offset:+5000]\n[00:01.00]Line"
        assertEquals(0L, LrcParser.parse(clampedZero).single().startTimeMs)
    }

    @Test
    fun clampsExtremeOffsetAndIgnoresInlineOffset() {
        val hugePositive = "[offset:+99999999999999999999]\n[00:10.00]Line"
        assertEquals(0L, LrcParser.parse(hugePositive).single().startTimeMs)

        val hugeNegative = "[offset:-99999999999999999999]\n[00:10.00]Line"
        assertEquals(3_610_000L, LrcParser.parse(hugeNegative).single().startTimeMs)

        val inlineOffset = "[00:10.00]Hello [offset:+5000]\n[00:12.00]World"
        assertEquals(listOf(10_000L, 12_000L), LrcParser.parse(inlineOffset).map { it.startTimeMs })
    }

    @Test
    fun parsesHourTimestampsAndWhitespaceBetweenLeadingTags() {
        val text = "[01:02:03.45]Hour line\n[00:05.00] [00:15.00]Spaced tags"
        val lines = LrcParser.parse(text)
        assertEquals(listOf(5_000L, 15_000L, 3_723_450L), lines.map { it.startTimeMs })
        assertEquals(
            listOf("Spaced tags", "Spaced tags", "Hour line"),
            lines.map { it.primaryText }
        )
    }

    @Test
    fun parsesColonCentisecondTimestampsWithoutConfusingWithHours() {
        val text = """
            [00:12:34]First
            [01:02:03]Second
            [00:12:345]Third
            [01:02:03.45]Hour line
        """.trimIndent()
        val lines = LrcParser.parse(text)
        assertEquals(
            listOf(12_340L, 12_345L, 62_030L, 3_723_450L),
            lines.map { it.startTimeMs }
        )
        assertEquals(
            listOf("First", "Third", "Second", "Hour line"),
            lines.map { it.primaryText }
        )
    }

    @Test
    fun plainTextFallsBackToUntimedLines() {
        val lines = LrcParser.parse("Plain one\r\n\r\nPlain two")
        assertEquals(2, lines.size)
        assertEquals(0L, lines[0].startTimeMs)
        assertEquals("Plain one", lines[0].primaryText)
        assertEquals("Plain two", lines[1].primaryText)
    }

    @Test
    fun emptyTextReturnsEmptyList() {
        assertEquals(emptyList<Any>(), LrcParser.parse(""))
    }

    @Test
    fun parsesOriginalRomanizationAndTranslationWithSameTimestamp() {
        val text = """
            [00:10.00]君のことが好きだ
            [00:10.00]kimi no koto ga suki da
            [00:10.00]我喜欢你
        """.trimIndent()
        val line = LrcParser.parse(text).single()
        assertEquals(10_000L, line.startTimeMs)
        assertEquals("君のことが好きだ", line.primaryText)
        assertEquals("我喜欢你", line.secondaryText)
        assertEquals("kimi no koto ga suki da", line.transliterationText)
        assertNull(line.endTimeMs)
    }

    @Test
    fun toleratesStrayHanCharacterInTransliteration() {
        val text = """
            [00:10.00]悔しい
            [00:10.00]悔 munoka? hagemu no ka?! minna de
            [00:10.00]后悔
        """.trimIndent()
        val line = LrcParser.parse(text).single()
        assertEquals("悔 munoka? hagemu no ka?! minna de", line.transliterationText)
        assertEquals("后悔", line.secondaryText)
        assertTrue(looksLikeTransliteration("悔 munoka? hagemu no ka?! minna de"))
    }

    @Test
    fun detectsTransliterationWhenItFollowsTranslation() {
        val text = """
            [00:10.00]君のことが好きだ
            [00:10.00]我喜欢你
            [00:10.00]kimi no koto ga suki da
        """.trimIndent()
        val line = LrcParser.parse(text).single()
        assertEquals("我喜欢你", line.secondaryText)
        assertEquals("kimi no koto ga suki da", line.transliterationText)
    }

    @Test
    fun deduplicatesRepeatedNoteLinesWithoutTransliteration() {
        val text = """
            [00:01.00]♪
            [00:01.00]♪
            [00:01.00]♪
            [00:02.00]Next
        """.trimIndent()
        val lines = LrcParser.parse(text)
        assertEquals(2, lines.size)
        assertEquals("♪", lines[0].primaryText)
        assertNull(lines[0].secondaryText)
        assertNull(lines[0].transliterationText)
        assertEquals("Next", lines[1].primaryText)
    }

    @Test
    fun parsesLastLineWithoutTrailingNewline() {
        val lines = LrcParser.parse("[00:01.00]First\n[00:02.00]Last")
        assertEquals(listOf("First", "Last"), lines.map { it.primaryText })
        assertEquals(2_000L, lines[1].startTimeMs)
    }

    @Test
    fun keepsMultipleNonLatinTranslationsInSecondaryText() {
        val text = """
            [00:10.00]Hello world
            [00:10.00]你好世界
            [00:10.00]こんにちは世界
        """.trimIndent()
        val line = LrcParser.parse(text).single()
        assertEquals("Hello world", line.primaryText)
        assertEquals("你好世界\nこんにちは世界", line.secondaryText)
        assertNull(line.transliterationText)
    }

    @Test
    fun stripsEnhancedLrcInlineTagsFromTimedLines() {
        val text = """
            [00:13.54]<00:13.54>みん<00:14.10>な<00:14.60>と
            [00:14.60]<00:14.60><00:14.70>
            [00:15.00]<00:15.00>Hello <00:15.50>world
            [00:16.00]a <3 b
        """.trimIndent()
        val lines = LrcParser.parse(text)
        assertEquals(3, lines.size)
        assertEquals(listOf(13_540L, 15_000L, 16_000L), lines.map { it.startTimeMs })
        assertEquals("みんなと", lines[0].primaryText)
        assertEquals("Hello world", lines[1].primaryText)
        assertEquals("a <3 b", lines[2].primaryText)
    }

    @Test
    fun classifiesTransliterationOnlyWhenLatinShareMeetsThreshold() {
        assertTrue(looksLikeTransliteration("悔 munoka? hagemu no ka?! minna de"))
        assertTrue(looksLikeTransliteration("kimi no koto ga suki da"))
        assertTrue(looksLikeTransliteration("suki da ♪ 123"))
        assertTrue(!looksLikeTransliteration("君のことが好きだ"))
        assertTrue(!looksLikeTransliteration("♪♪♪"))
        assertTrue(!looksLikeTransliteration(""))
        assertTrue(!looksLikeTransliteration("abc 日本語"))
    }

    @Test
    fun isTimedLinesDistinguishesTimedAndUntimed() {
        assertFalse(LrcParser.isTimedLines(emptyList()))
        assertFalse(
            LrcParser.isTimedLines(
                listOf(
                    LrcLine(startTimeMs = 0L, primaryText = "Plain one"),
                    LrcLine(startTimeMs = 0L, primaryText = "Plain two")
                )
            )
        )
        assertTrue(LrcParser.isTimedLines(listOf(LrcLine(startTimeMs = 500L, primaryText = "A"))))
        assertTrue(
            LrcParser.isTimedLines(
                listOf(LrcLine(startTimeMs = 0L, endTimeMs = 1_000L, primaryText = "A"))
            )
        )
    }

    @Test
    fun applyOffsetAdvancesDelaysClampsAndLeavesUntimedUnchanged() {
        val timed = listOf(
            LrcLine(startTimeMs = 500L, endTimeMs = 1_500L, primaryText = "First"),
            LrcLine(startTimeMs = 2_000L, endTimeMs = 3_000L, primaryText = "Second")
        )

        val advanced = LrcParser.applyOffset(timed, offsetMs = 700L)
        assertEquals(listOf(0L, 1_300L), advanced.map { it.startTimeMs })
        assertEquals(listOf(800L, 2_300L), advanced.map { it.endTimeMs })

        val delayed = LrcParser.applyOffset(timed, offsetMs = -500L)
        assertEquals(listOf(1_000L, 2_500L), delayed.map { it.startTimeMs })
        assertEquals(listOf(2_000L, 3_500L), delayed.map { it.endTimeMs })

        val clamped = LrcParser.applyOffset(timed, offsetMs = 10_000_000L)
        assertEquals(listOf(0L, 0L), clamped.map { it.startTimeMs })
        assertEquals(listOf(0L, 0L), clamped.map { it.endTimeMs })

        assertEquals(timed, LrcParser.applyOffset(timed, offsetMs = 0L))

        val untimed = listOf(LrcLine(startTimeMs = 0L, primaryText = "Plain"))
        assertEquals(untimed, LrcParser.applyOffset(untimed, offsetMs = -500L))
    }

    @Test
    fun updateOrInsertOffsetTagInsertsUpdatesAccumulatesRemovesAndPreservesCrlf() {
        val plain = "[00:01.00]Line"
        assertEquals(plain, LrcParser.updateOrInsertOffsetTag(plain, 0L))
        assertEquals("[offset:500]\n[00:01.00]Line", LrcParser.updateOrInsertOffsetTag(plain, 500L))
        assertEquals(
            "[offset:250]\n[00:01.00]Line",
            LrcParser.updateOrInsertOffsetTag("\uFEFF[00:01.00]Line", 250L)
        )

        val withExisting = "[ti:Song]\n[OFFSET:+500]\n[00:01.00]Line"
        assertEquals(
            "[ti:Song]\n[offset:800]\n[00:01.00]Line",
            LrcParser.updateOrInsertOffsetTag(withExisting, 300L)
        )
        assertEquals(
            "[ti:Song]\n[00:01.00]Line",
            LrcParser.updateOrInsertOffsetTag(withExisting, -500L)
        )

        val crlf = "[ti:Song]\r\n[offset:200]\r\n[00:01.00]Line"
        assertEquals(
            "[ti:Song]\r\n[offset:-100]\r\n[00:01.00]Line",
            LrcParser.updateOrInsertOffsetTag(crlf, -300L)
        )

        val mixedLineEndings = "[offset:500]\n[00:01.00]First\r\n[00:02.00]Second"
        assertEquals(
            "[offset:800]\r\n[00:01.00]First\r\n[00:02.00]Second",
            LrcParser.updateOrInsertOffsetTag(mixedLineEndings, 300L)
        )

        val duplicateOffsets = "[offset:500]\n[offset:100]\n[00:01.00]Line"
        assertEquals(
            "[00:01.00]Line",
            LrcParser.updateOrInsertOffsetTag(duplicateOffsets, -500L)
        )
        assertEquals(
            "[offset:700]\n[00:01.00]Line",
            LrcParser.updateOrInsertOffsetTag(duplicateOffsets, 200L)
        )
    }

    @Test
    fun hasBinaryNullBytesAllowsTextAndUtf16BomAndRejectsNulls() {
        assertFalse(LrcParser.hasBinaryNullBytes("[00:01.00]Hello 世界".toByteArray(Charsets.UTF_8)))
        assertTrue(
            LrcParser.hasBinaryNullBytes(byteArrayOf('a'.code.toByte(), 0, 'b'.code.toByte()))
        )

        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 'A'.code.toByte(), 0)
        val utf16Be = byteArrayOf(0xFE.toByte(), 0xFF.toByte(), 0, 'A'.code.toByte())
        assertFalse(LrcParser.hasBinaryNullBytes(utf16Le))
        assertFalse(LrcParser.hasBinaryNullBytes(utf16Be))
    }
}
