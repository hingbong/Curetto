package app.curetto.player.core.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
