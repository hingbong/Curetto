package app.curetto.player.core.scanner

import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsSource
import app.curetto.player.core.model.TrackLyricsPreference
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser

class LyricsResolverTest {
    private lateinit var originalParserFactory: () -> XmlPullParser

    @Before
    fun setUp() {
        originalParserFactory = TtmlParser.parserFactory
        TtmlParser.parserFactory = { KXmlParser() }
    }

    @After
    fun tearDown() {
        TtmlParser.parserFactory = originalParserFactory
    }

    @Test
    fun skipsUnreadableSidecars() = runTest {
        val damaged = "content://media/external/file/7"
        val missing = "content://media/external/file/8"
        val lrc = "content://media/external/file/9"
        fun read(uri: String): ByteArray? = when (uri) {
            damaged -> "<body><p>truncated".toByteArray()
            lrc -> "[00:01]External".toByteArray()
            else -> null
        }
        suspend fun bind(vararg candidates: Pair<String, Int>): String? {
            val chosen = selectReadableLyricsCandidate(candidates.toList(), ::read)
            val result = ExternalLyricsScanResult(
                files = chosen?.let { mapOf("song" to it.first) }.orEmpty(),
                mediaStoreComplete = true
            )
            return result.resolveUri("song", damaged)
        }
        for (uri in listOf(bind(damaged to 3), bind(damaged to 3, missing to 2))) {
            assertEquals(null, uri)
            val resolved = LyricsResolver.resolve(uri, "Embedded", ::read)
            assertEquals(LyricsSource.EMBEDDED, resolved.info.source)
        }
        val selected = bind(damaged to 3, lrc to 2)
        assertEquals(lrc, selected)
        val lines = LyricsResolver.resolveLines(selected, "Embedded", ::read)
        assertEquals("External", lines.single().primaryText)
        val stale = LyricsResolver.resolveLines(damaged, "Embedded", ::read)
        assertEquals("Embedded", stale.single().primaryText)
    }

    @Test
    fun skipsReadingSingleTrustedExistingSidecar() = runTest {
        val uri = "content://media/external/file/7"
        var reads = 0
        val selected = selectReadableLyricsCandidate(
            candidates = listOf(uri to 2),
            read = {
                reads++
                "[00:01]External".toByteArray()
            },
            canSkipSingleValidation = { it == uri }
        )
        assertEquals(uri to 2, selected)
        assertEquals(0, reads)
    }

    @Test
    fun validatesMultipleCandidatesEvenWhenTrusted() = runTest {
        val ttml = "content://media/external/file/7"
        val lrc = "content://media/external/file/8"
        var reads = 0
        val selected = selectReadableLyricsCandidate(
            candidates = listOf(ttml to 3, lrc to 2),
            read = { uri ->
                reads++
                if (uri == ttml) "<body><p>broken".toByteArray() else "[00:01]Ok".toByteArray()
            },
            canSkipSingleValidation = { true }
        )
        assertEquals(lrc to 2, selected)
        assertEquals(2, reads)
    }

    @Test
    fun usesCachedReadabilityWithoutRereading() = runTest {
        val damaged = "content://media/external/file/7"
        val lrc = "content://media/external/file/8"
        val cache = mutableMapOf<Pair<String, Boolean>, Boolean>()
        var reads = 0
        fun read(uri: String): ByteArray {
            reads++
            return if (uri == damaged) {
                "<body><p>broken".toByteArray()
            } else {
                "[00:01]Ok".toByteArray()
            }
        }
        val first = selectReadableLyricsCandidate(
            candidates = listOf(damaged to 3, lrc to 2),
            read = ::read,
            cachedReadability = { uri, isTtml -> cache[uri to isTtml] },
            onValidated = { uri, isTtml, readable -> cache[uri to isTtml] = readable }
        )
        assertEquals(lrc to 2, first)
        assertEquals(2, reads)

        val second = selectReadableLyricsCandidate(
            candidates = listOf(damaged to 3, lrc to 2),
            read = ::read,
            cachedReadability = { uri, isTtml -> cache[uri to isTtml] },
            onValidated = { uri, isTtml, readable -> cache[uri to isTtml] = readable }
        )
        assertEquals(lrc to 2, second)
        assertEquals(2, reads)
    }

    @Test
    fun readsTtmlAfterALongXmlComment() = runTest {
        val uri = "content://media/external/file/7"
        val bytes = (
            "<!--" + "comment ".repeat(100) + "-->" +
                "<tt><body><p begin=\"0s\" dur=\"1s\">Line</p></body></tt>"
            ).toByteArray()
        val selected = selectReadableLyricsCandidate(listOf(uri to 3), read = { bytes })
        assertEquals(uri to 3, selected)
        val lyrics = LyricsResolver.resolve(selected?.first, "Embedded", { bytes })
        assertEquals(LyricsSource.EXTERNAL_TTML, lyrics.info.source)
        assertEquals("Line", lyrics.lines.single().primaryText)
    }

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

    @Test
    fun inspectTextDetectsTtmlAndDefaultsPlainAndLrcToLrc() {
        val plain = LyricsResolver.inspectText("Line one\nLine two")
        assertEquals(LyricsFileFormat.LRC, plain.detectedFormat)
        assertFalse(plain.isTimed)
        assertEquals(2, plain.lines.size)

        val lrc = LyricsResolver.inspectText("[00:01.00]Original\n[00:01.00]Translated")
        assertEquals(LyricsFileFormat.LRC, lrc.detectedFormat)
        assertTrue(lrc.isTimed)
        assertTrue(lrc.hasTranslation)

        val ttml = LyricsResolver.inspectText(
            """<tt xmlns="http://www.w3.org/ns/ttml"><body><p begin="1s">Hi</p></body></tt>"""
        )
        assertEquals(LyricsFileFormat.TTML, ttml.detectedFormat)
        assertTrue(ttml.isTimed)
    }

    @Test
    fun inspectBytesHandlesTxtNullRejectionAndStaticOrTimedTxt() {
        val binaryTxt = byteArrayOf('H'.code.toByte(), 'i'.code.toByte(), 0, '!'.code.toByte())
        assertEquals(
            null,
            LyricsResolver.inspectBytes(binaryTxt, fileFormatHint = LyricsFileFormat.TXT)
        )

        val staticTxt = LyricsResolver.inspectBytes(
            "Plain line one\nPlain line two".toByteArray(),
            fileFormatHint = LyricsFileFormat.TXT
        )
        assertTrue(staticTxt != null)
        assertEquals(LyricsFileFormat.LRC, staticTxt?.detectedFormat)
        assertFalse(staticTxt?.isTimed ?: true)

        val timedTxt = LyricsResolver.inspectBytes(
            "[00:02.00]Timed inside txt".toByteArray(),
            fileFormatHint = LyricsFileFormat.TXT
        )
        assertTrue(timedTxt != null)
        assertTrue(timedTxt?.isTimed ?: false)

        val malformedTtml = "<tt><body><p begin=\"1s\">broken".toByteArray()
        assertEquals(
            null,
            LyricsResolver.inspectBytes(malformedTtml, fileFormatHint = LyricsFileFormat.LRC)
        )
    }

    @Test
    fun resolveWithCandidatesPrefersTimedEmbeddedOverStaticTxt() {
        val files = listOf(
            ExternalLyricsCandidateInput("u://txt", "song.txt", LyricsFileFormat.TXT)
        )
        val resolved = LyricsResolver.resolveWithCandidates(
            externalFiles = files,
            embeddedLyrics = "[00:03.00]Timed embedded",
            preference = null,
            readExternalBytes = { "Static plain text".toByteArray() }
        )

        assertEquals(LyricsSource.EMBEDDED, resolved.info.source)
        assertTrue(resolved.info.isTimed)
        assertTrue(resolved.info.hasExternalLrc)
        assertTrue(resolved.info.hasEmbeddedLyrics)
        assertEquals(1, resolved.info.externalCount)
        assertEquals(null, resolved.info.activeFileName)
        assertFalse(resolved.info.isManualSelection)
    }

    @Test
    fun resolveWithCandidatesRanksTimedFormatsTtmlOverLrcOverTxt() {
        val ttml = """<tt><body><p begin="1s">TTML</p></body></tt>""".toByteArray()
        val lrc = "[00:01.00]LRC".toByteArray()
        val txt = "[00:01.00]TXT".toByteArray()
        val map = mapOf("u://ttml" to ttml, "u://lrc" to lrc, "u://txt" to txt)

        val all = listOf(
            ExternalLyricsCandidateInput("u://txt", "song.txt", LyricsFileFormat.TXT),
            ExternalLyricsCandidateInput("u://lrc", "song.lrc", LyricsFileFormat.LRC),
            ExternalLyricsCandidateInput("u://ttml", "song.ttml", LyricsFileFormat.TTML)
        )
        val ttmlWinner = LyricsResolver.resolveWithCandidates(
            externalFiles = all,
            embeddedLyrics = "[00:01.00]Embedded",
            preference = null,
            readExternalBytes = { map[it] }
        )
        assertEquals(LyricsSource.EXTERNAL_TTML, ttmlWinner.info.source)
        assertEquals("song.ttml", ttmlWinner.info.activeFileName)
        assertEquals(3, ttmlWinner.info.externalCount)

        val lrcWinner = LyricsResolver.resolveWithCandidates(
            externalFiles = all.filter { it.format != LyricsFileFormat.TTML },
            embeddedLyrics = "[00:01.00]Embedded",
            preference = null,
            readExternalBytes = { map[it] }
        )
        assertEquals(LyricsSource.EXTERNAL_LRC, lrcWinner.info.source)
        assertEquals("song.lrc", lrcWinner.info.activeFileName)

        val txtWinner = LyricsResolver.resolveWithCandidates(
            externalFiles = all.filter { it.format == LyricsFileFormat.TXT },
            embeddedLyrics = "[00:01.00]Embedded",
            preference = null,
            readExternalBytes = { map[it] }
        )
        assertEquals(LyricsSource.EXTERNAL_TXT, txtWinner.info.source)
        assertEquals("song.txt", txtWinner.info.activeFileName)
    }

    @Test
    fun resolveWithCandidatesSupportsManualModesFallbackAndOffset() {
        val ttml = """<tt><body><p begin="2s">TTML</p></body></tt>""".toByteArray()
        val lrc = "[00:02.00]LRC".toByteArray()
        val map = mapOf("u://ttml" to ttml, "u://lrc" to lrc)
        val files = listOf(
            ExternalLyricsCandidateInput("u://ttml", "song.ttml", LyricsFileFormat.TTML),
            ExternalLyricsCandidateInput("u://lrc", "song.lrc", LyricsFileFormat.LRC)
        )

        val manualLrc = LyricsResolver.resolveWithCandidates(
            externalFiles = files,
            embeddedLyrics = "[00:05.00]Embedded",
            preference = TrackLyricsPreference(
                trackFingerprint = "fp",
                selectionMode = LyricsSelectionMode.EXTERNAL_FILE,
                selectedFileName = "SONG.LRC",
                offsetMs = 500L
            ),
            readExternalBytes = { map[it] }
        )
        assertEquals(LyricsSource.EXTERNAL_LRC, manualLrc.info.source)
        assertEquals("song.lrc", manualLrc.info.activeFileName)
        assertTrue(manualLrc.info.isManualSelection)
        assertEquals(500L, manualLrc.info.offsetMs)
        assertEquals(1_500L, manualLrc.lines.single().startTimeMs)

        val manualEmbedded = LyricsResolver.resolveWithCandidates(
            externalFiles = files,
            embeddedLyrics = "[00:05.00]Embedded",
            preference = TrackLyricsPreference(
                trackFingerprint = "fp",
                selectionMode = LyricsSelectionMode.EMBEDDED,
                offsetMs = -250L
            ),
            readExternalBytes = { map[it] }
        )
        assertEquals(LyricsSource.EMBEDDED, manualEmbedded.info.source)
        assertTrue(manualEmbedded.info.isManualSelection)
        assertEquals(null, manualEmbedded.info.activeFileName)
        assertEquals(5_250L, manualEmbedded.lines.single().startTimeMs)

        val manualNone = LyricsResolver.resolveWithCandidates(
            externalFiles = files,
            embeddedLyrics = "[00:05.00]Embedded",
            preference = TrackLyricsPreference(
                trackFingerprint = "fp",
                selectionMode = LyricsSelectionMode.NONE
            ),
            readExternalBytes = { map[it] }
        )
        assertEquals(LyricsSource.NONE, manualNone.info.source)
        assertTrue(manualNone.info.isManualSelection)
        assertTrue(manualNone.info.hasExternalLrc)
        assertTrue(manualNone.info.hasEmbeddedLyrics)
        assertTrue(manualNone.lines.isEmpty())

        val deletedFallback = LyricsResolver.resolveWithCandidates(
            externalFiles = files,
            embeddedLyrics = "[00:05.00]Embedded",
            preference = TrackLyricsPreference(
                trackFingerprint = "fp",
                selectionMode = LyricsSelectionMode.EXTERNAL_FILE,
                selectedFileName = "deleted.lrc"
            ),
            readExternalBytes = { map[it] }
        )
        assertEquals(LyricsSource.EXTERNAL_TTML, deletedFallback.info.source)
        assertEquals("song.ttml", deletedFallback.info.activeFileName)
        assertFalse(deletedFallback.info.isManualSelection)
    }
}
