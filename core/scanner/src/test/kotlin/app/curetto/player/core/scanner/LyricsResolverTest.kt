package app.curetto.player.core.scanner

import app.curetto.player.core.model.LyricsSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsResolverTest {
    @Test
    fun externalFileWinsAndReportsBothSources() {
        val resolved = LyricsResolver.resolve(
            externalLrcUri = "content://lrc/1",
            embeddedLyrics = "[00:02.00]Embedded",
            readExternalBytes = { "[00:01.00]External".toByteArray() }
        )

        assertEquals(LyricsSource.EXTERNAL_LRC, resolved.info.source)
        assertTrue(resolved.info.hasExternalLrc)
        assertTrue(resolved.info.hasEmbeddedLyrics)
        assertEquals(listOf("External"), resolved.lines.map { it.primaryText })
        assertEquals(listOf(1_000L), resolved.lines.map { it.startTimeMs })
    }

    @Test
    fun fallsBackToEmbeddedWhenExternalIsUnavailable() {
        val resolved = LyricsResolver.resolve(
            externalLrcUri = "content://lrc/1",
            embeddedLyrics = "[00:02.00]Embedded",
            readExternalBytes = { null }
        )

        assertEquals(LyricsSource.EMBEDDED, resolved.info.source)
        assertTrue(resolved.info.hasExternalLrc)
        assertTrue(resolved.info.hasEmbeddedLyrics)
        assertEquals(listOf("Embedded"), resolved.lines.map { it.primaryText })
    }

    @Test
    fun fallsBackToEmbeddedWhenExternalIsEmptyOrMetadataOnly() {
        val emptyExternal = LyricsResolver.resolve(
            externalLrcUri = "content://lrc/1",
            embeddedLyrics = "Plain embedded",
            readExternalBytes = { ByteArray(0) }
        )
        val metadataOnlyExternal = LyricsResolver.resolve(
            externalLrcUri = "content://lrc/1",
            embeddedLyrics = "Plain embedded",
            readExternalBytes = { "[ar:Artist]\n[ti:Song]".toByteArray() }
        )

        assertEquals(LyricsSource.EMBEDDED, emptyExternal.info.source)
        assertEquals(LyricsSource.EMBEDDED, metadataOnlyExternal.info.source)
        assertEquals(listOf("Plain embedded"), metadataOnlyExternal.lines.map { it.primaryText })
    }

    @Test
    fun metadataOnlyEmbeddedLyricsReportNone() {
        val resolved = LyricsResolver.resolve(
            externalLrcUri = null,
            embeddedLyrics = "[ti:Song]\n[ar:Artist]",
            readExternalBytes = { null }
        )

        assertEquals(LyricsSource.NONE, resolved.info.source)
        assertFalse(resolved.info.hasExternalLrc)
        assertFalse(resolved.info.hasEmbeddedLyrics)
        assertTrue(resolved.lines.isEmpty())
    }

    @Test
    fun blankExternalUriIsTreatedAsAbsent() {
        var readCalled = false
        val resolved = LyricsResolver.resolve(
            externalLrcUri = "   ",
            embeddedLyrics = "Embedded",
            readExternalBytes = {
                readCalled = true
                "[00:01.00]External".toByteArray()
            }
        )

        assertFalse(readCalled)
        assertEquals(LyricsSource.EMBEDDED, resolved.info.source)
        assertFalse(resolved.info.hasExternalLrc)
        assertTrue(resolved.info.hasEmbeddedLyrics)
    }

    @Test
    fun missingLyricsReportNone() {
        val resolved = LyricsResolver.resolve(
            externalLrcUri = null,
            embeddedLyrics = null,
            readExternalBytes = { null }
        )

        assertEquals(LyricsSource.NONE, resolved.info.source)
        assertFalse(resolved.info.hasExternalLrc)
        assertFalse(resolved.info.hasEmbeddedLyrics)
        assertTrue(resolved.lines.isEmpty())
    }

    @Test
    fun unusableExternalWithoutEmbeddedReportsNoneButTracksExternal() {
        val resolved = LyricsResolver.resolve(
            externalLrcUri = "content://lrc/1",
            embeddedLyrics = "   ",
            readExternalBytes = { null }
        )

        assertEquals(LyricsSource.NONE, resolved.info.source)
        assertTrue(resolved.info.hasExternalLrc)
        assertFalse(resolved.info.hasEmbeddedLyrics)
        assertTrue(resolved.lines.isEmpty())
    }

    @Test
    fun resolvesExtensionlessContentUriWithTtmlBytes() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div><p begin="1.000" end="2.500">External TTML</p></div></body>
            </tt>
        """.trimIndent()
        val resolved = LyricsResolver.resolve(
            externalLrcUri = "content://lyrics/42",
            embeddedLyrics = null,
            readExternalBytes = { ttml.toByteArray() }
        )

        assertEquals(LyricsSource.EXTERNAL_TTML, resolved.info.source)
        assertTrue(resolved.info.hasExternalLrc)
        assertFalse(resolved.info.hasEmbeddedLyrics)
        assertEquals(listOf("External TTML"), resolved.lines.map { it.primaryText })
        assertEquals(listOf(1_000L), resolved.lines.map { it.startTimeMs })
        assertEquals(listOf(2_500L), resolved.lines.map { it.endTimeMs })
    }

    @Test
    fun malformedTtmlExternalFallsBackToEmbeddedLyrics() {
        val malformedTtml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tt xmlns="http://www.w3.org/ns/ttml"><body><div>
              <p begin="1.000">Unclosed line
            </div></body></tt>
        """.trimIndent()
        val resolved = LyricsResolver.resolve(
            externalLrcUri = "content://lyrics/42",
            embeddedLyrics = "[00:02.00]Embedded",
            readExternalBytes = { malformedTtml.toByteArray() }
        )

        assertEquals(LyricsSource.EMBEDDED, resolved.info.source)
        assertTrue(resolved.info.hasExternalLrc)
        assertTrue(resolved.info.hasEmbeddedLyrics)
        assertEquals(listOf("Embedded"), resolved.lines.map { it.primaryText })
    }

    @Test
    fun malformedSniffedTtmlWithoutEmbeddedReportsNone() {
        val resolved = LyricsResolver.resolve(
            externalLrcUri = "content://lyrics/42",
            embeddedLyrics = null,
            readExternalBytes = { "<tt><body><p begin=\"1\">broken".toByteArray() }
        )

        assertEquals(LyricsSource.NONE, resolved.info.source)
        assertTrue(resolved.info.hasExternalLrc)
        assertFalse(resolved.info.hasEmbeddedLyrics)
        assertTrue(resolved.lines.isEmpty())
    }

    @Test
    fun parsesEmbeddedTtmlString() {
        val embeddedTtml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div><p begin="3.000" end="4.000">Embedded TTML</p></div></body>
            </tt>
        """.trimIndent()
        val resolved = LyricsResolver.resolve(
            externalLrcUri = null,
            embeddedLyrics = embeddedTtml,
            readExternalBytes = { null }
        )

        assertEquals(LyricsSource.EMBEDDED, resolved.info.source)
        assertFalse(resolved.info.hasExternalLrc)
        assertTrue(resolved.info.hasEmbeddedLyrics)
        assertEquals(listOf("Embedded TTML"), resolved.lines.map { it.primaryText })
        assertEquals(listOf(3_000L), resolved.lines.map { it.startTimeMs })
        assertEquals(listOf(4_000L), resolved.lines.map { it.endTimeMs })
    }

    @Test
    fun externalTtmlStillReportsExternalLyricsBound() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div><p begin="1.000" end="2.000">TTML line</p></div></body>
            </tt>
        """.trimIndent()
        val resolved = LyricsResolver.resolve(
            externalLrcUri = "content://lyrics/7.ttml",
            embeddedLyrics = "[00:05.00]Embedded",
            readExternalBytes = { ttml.toByteArray() }
        )

        assertEquals(LyricsSource.EXTERNAL_TTML, resolved.info.source)
        assertTrue(resolved.info.hasExternalLrc)
        assertTrue(resolved.info.hasEmbeddedLyrics)
        assertEquals(listOf("TTML line"), resolved.lines.map { it.primaryText })
    }
}
