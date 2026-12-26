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
}
