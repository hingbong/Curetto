package app.curetto.player.core.scanner

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class Mp4TagReaderLyricsTest {
    @Test
    fun readsUtf8LyricsFromIlst() {
        val lyrics = "[00:01.00]こんにちは World"
        val file = mp4WithMeta(
            metaWithVersionFlags = true,
            ilstPayload = lyricsItem(
                typeIndicator = 1,
                payload = "  $lyrics\n".toByteArray(StandardCharsets.UTF_8)
            )
        )

        val tags = Mp4TagReader.read(ByteArrayInputStream(file), file.size.toLong())

        assertNotNull(tags)
        assertEquals(lyrics, tags?.lyrics)
        assertEquals("M4A", tags?.format)
    }

    @Test
    fun readsUtf16BeLyricsFromIlst() {
        val lyrics = "[00:05.00]星が降る夜"
        val file = mp4WithMeta(
            metaWithVersionFlags = false,
            ilstPayload = lyricsItem(
                typeIndicator = 2,
                payload = lyrics.toByteArray(StandardCharsets.UTF_16BE)
            )
        )

        val tags = Mp4TagReader.read(ByteArrayInputStream(file), file.size.toLong())

        assertNotNull(tags)
        assertEquals(lyrics, tags?.lyrics)
    }

    @Test
    fun readsUtf16LeAndBeWithBomAndStripsUtf8Bom() {
        val lyrics = "[00:05.00]星が降る夜"
        val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            lyrics.toByteArray(StandardCharsets.UTF_16LE)
        val utf16BeBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            lyrics.toByteArray(StandardCharsets.UTF_16BE)
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            lyrics.toByteArray(StandardCharsets.UTF_8)

        val leFile = mp4WithMeta(
            metaWithVersionFlags = false,
            ilstPayload = lyricsItem(typeIndicator = 2, payload = utf16LeBom)
        )
        val beFile = mp4WithMeta(
            metaWithVersionFlags = false,
            ilstPayload = lyricsItem(typeIndicator = 2, payload = utf16BeBom)
        )
        val utf8File = mp4WithMeta(
            metaWithVersionFlags = true,
            ilstPayload = lyricsItem(typeIndicator = 1, payload = utf8Bom)
        )

        val leTags = Mp4TagReader.read(ByteArrayInputStream(leFile), leFile.size.toLong())
        val beTags = Mp4TagReader.read(ByteArrayInputStream(beFile), beFile.size.toLong())
        val utf8Tags = Mp4TagReader.read(ByteArrayInputStream(utf8File), utf8File.size.toLong())

        assertEquals(lyrics, leTags?.lyrics)
        assertEquals(lyrics, beTags?.lyrics)
        assertEquals(lyrics, utf8Tags?.lyrics)
    }

    @Test
    fun ignoresBomOnlyLyricsPayloads() {
        val bomPayloads = listOf(
            2 to byteArrayOf(0xFF.toByte(), 0xFE.toByte()),
            2 to byteArrayOf(0xFE.toByte(), 0xFF.toByte()),
            1 to byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        )
        for ((typeIndicator, payload) in bomPayloads) {
            val file = mp4WithMeta(
                metaWithVersionFlags = true,
                ilstPayload = lyricsItem(typeIndicator = typeIndicator, payload = payload)
            )
            assertNull(Mp4TagReader.read(ByteArrayInputStream(file), file.size.toLong()))
        }
    }

    @Test
    fun readsAlacMetadataAlongsideLyrics() {
        val lyrics = "[00:02.00]ALAC line"
        val alacConfig = ByteArray(24).apply {
            this[5] = 16
            writeIntBE(this, 16, 1_411_200)
            writeIntBE(this, 20, 44_100)
        }
        val alacMagicBox = box(
            "alac",
            ByteArray(4) + alacConfig
        )
        val alacEntryPayload = ByteArray(28) + alacMagicBox
        val stsdPayload = ByteArray(4) +
            intBEBytes(1) +
            box("alac", alacEntryPayload)
        val trakBox = box(
            "trak",
            box("mdia", box("minf", box("stbl", box("stsd", stsdPayload))))
        )
        val udtaBox = box(
            "udta",
            box(
                "meta",
                ByteArray(4) + box(
                    "ilst",
                    lyricsItem(1, lyrics.toByteArray(StandardCharsets.UTF_8))
                )
            )
        )
        val moovBox = box("moov", trakBox + udtaBox)
        val mdatBox = box("mdat", ByteArray(32))
        val file = moovBox + mdatBox

        val tags = Mp4TagReader.read(ByteArrayInputStream(file), file.size.toLong())

        assertNotNull(tags)
        assertEquals("ALAC", tags?.format)
        assertEquals(44_100, tags?.sampleRate)
        assertEquals(16, tags?.bitDepth)
        assertEquals(1_411_200, tags?.bitRate)
        assertEquals(lyrics, tags?.lyrics)
        assertEquals(moovBox.size.toLong() + 8L, tags?.audioStartOffset)
    }

    @Test
    fun ignoresBlankAndOversizedLyrics() {
        val blankFile = mp4WithMeta(
            metaWithVersionFlags = true,
            ilstPayload = lyricsItem(
                typeIndicator = 1,
                payload = "   \r\n\t  ".toByteArray(StandardCharsets.UTF_8)
            )
        )
        assertNull(Mp4TagReader.read(ByteArrayInputStream(blankFile), blankFile.size.toLong()))

        val oversizedPayload = ByteArray(2 * 1024 * 1024 + 16) { 'a'.code.toByte() }
        val oversizedFile = mp4WithMeta(
            metaWithVersionFlags = true,
            ilstPayload = lyricsItem(typeIndicator = 1, payload = oversizedPayload)
        ) + box("mdat", ByteArray(16))

        val tags = Mp4TagReader.read(
            ByteArrayInputStream(oversizedFile),
            oversizedFile.size.toLong()
        )
        assertNotNull(tags)
        assertNull(tags?.lyrics)
    }

    @Test
    fun ignoresMalformedDataBoxAndBinaryTypeIndicator() {
        val malformedData = box("\u00A9lyr", ByteArray(4) + "data".toByteArray() + ByteArray(8))
        val binaryType = lyricsItem(
            typeIndicator = 13,
            payload = "not-text".toByteArray(StandardCharsets.UTF_8)
        )
        val file = mp4WithMeta(
            metaWithVersionFlags = true,
            ilstPayload = malformedData + binaryType
        )

        assertNull(Mp4TagReader.read(ByteArrayInputStream(file), file.size.toLong()))
    }

    private fun mp4WithMeta(metaWithVersionFlags: Boolean, ilstPayload: ByteArray): ByteArray {
        val metaPayload = (if (metaWithVersionFlags) ByteArray(4) else ByteArray(0)) +
            box("ilst", ilstPayload)
        return box("moov", box("udta", box("meta", metaPayload)))
    }

    private fun lyricsItem(typeIndicator: Int, payload: ByteArray): ByteArray {
        val dataPayload = intBEBytes(typeIndicator) + ByteArray(4) + payload
        return box("\u00A9lyr", box("data", dataPayload))
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(8 + payload.size)
        out.write(intBEBytes(8 + payload.size))
        out.write(type.toByteArray(StandardCharsets.ISO_8859_1))
        out.write(payload)
        return out.toByteArray()
    }

    private fun intBEBytes(value: Int): ByteArray = byteArrayOf(
        ((value ushr 24) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte()
    )

    private fun writeIntBE(target: ByteArray, offset: Int, value: Int) {
        target[offset] = ((value ushr 24) and 0xFF).toByte()
        target[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        target[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        target[offset + 3] = (value and 0xFF).toByte()
    }
}
