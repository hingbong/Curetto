package app.curetto.player.core.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {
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
        val text = "[ti:Song]\n[ar:Artist]\n[offset:+500]\n[00:01.00]Line"
        val lines = LrcParser.parse(text)
        assertEquals(1, lines.size)
        assertEquals(1500L, lines[0].startTimeMs)
        assertEquals("Line", lines[0].primaryText)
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
}
