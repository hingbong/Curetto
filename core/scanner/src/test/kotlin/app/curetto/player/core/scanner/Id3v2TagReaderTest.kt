package app.curetto.player.core.scanner

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Id3v2TagReaderTest {
    @Test
    fun readsId3v23FramesAndSkipsAudioFrames() {
        val frames = listOf(
            frame("TIT2", textPayload(0, "Song Title"), 3),
            frame("TPE1", textPayload(1, "Artist A"), 3),
            frame("TPE2", textPayload(1, "Album Artist"), 3),
            frame("TALB", textPayload(0, "Album Name"), 3),
            frame("TYER", textPayload(0, "2019"), 3),
            frame("TRCK", textPayload(0, "3/12"), 3),
            frame("TPOS", textPayload(0, "2/3"), 3),
            frame("TCON", textPayload(0, "(17)Rock"), 3),
            frame("TSOT", textPayload(0, "Song Sort"), 3),
            frame("TSOP", textPayload(0, "Artist Sort"), 3),
            frame("USLT", lyricsPayload(0, "eng", "", "Hello lyrics"), 3),
            frame("APIC", apicPayload(), 3)
        )
        val tag = buildTag(3, frames)
        val audio = ByteArray(32) { 0x55 }
        val tags = Id3v2TagReader.read(tag + audio)
        assertNotNull(tags)
        tags!!
        assertEquals("Song Title", tags.title)
        assertEquals(listOf("Artist A"), tags.artists)
        assertEquals(listOf("Album Artist"), tags.albumArtists)
        assertEquals("Album Name", tags.album)
        assertEquals(2019, tags.year)
        assertEquals(3, tags.trackNumber)
        assertEquals(2, tags.discNumber)
        assertEquals(listOf("(17)Rock"), tags.genres)
        assertEquals("Song Sort", tags.titleSort)
        assertEquals("Artist Sort", tags.artistSort)
        assertEquals("Hello lyrics", tags.lyrics)
        assertTrue(tags.hasArtwork)
        assertEquals(tag.size.toLong(), tags.audioStartOffset)
        assertEquals((tag.size + audio.size).toLong(), tags.audioEndOffset)
    }

    @Test
    fun readsId3v24Utf8AndMultiValueArtists() {
        val frames = listOf(
            frame("TIT2", textPayload(3, "夜に駆ける"), 4),
            frame("TPE1", textPayload(3, "A\u0000B"), 4),
            frame("TPE2", textPayload(3, "Album Artist"), 4),
            frame("TIT1", textPayload(3, "Group Title"), 4),
            frame("TDRC", textPayload(3, "2021-03-04"), 4),
            frame("TCON", textPayload(3, "J-Pop\u0000Anime"), 4),
            frame("APIC", apicPayload(), 4)
        )
        val tag = buildTag(4, frames)
        val tags = Id3v2TagReader.read(tag)
        assertNotNull(tags)
        tags!!
        assertEquals("夜に駆ける", tags.title)
        assertEquals(listOf("A", "B"), tags.artists)
        assertEquals(listOf("Album Artist"), tags.albumArtists)
        assertEquals("Group Title", tags.contentGroup)
        assertEquals(2021, tags.year)
        assertEquals(listOf("J-Pop", "Anime"), tags.genres)
        assertTrue(tags.hasArtwork)
        assertEquals(tag.size.toLong(), tags.audioStartOffset)
    }

    @Test
    fun handlesTagLevelUnsynchronisation() {
        val frames = listOf(frame("TIT2", textPayload(1, "Unsync Song"), 3))
        val body = frames.fold(ByteArray(0)) { acc, bytes -> acc + bytes }
        val unsyncedBody = unsynchronise(body)
        val header = ByteArray(10)
        header[0] = 'I'.code.toByte()
        header[1] = 'D'.code.toByte()
        header[2] = '3'.code.toByte()
        header[3] = 3
        header[5] = 0x80.toByte()
        synchsafe(unsyncedBody.size).copyInto(header, 6)
        val tag = header + unsyncedBody
        val tags = Id3v2TagReader.read(tag)
        assertNotNull(tags)
        tags!!
        assertEquals("Unsync Song", tags.title)
        assertEquals(tag.size.toLong(), tags.audioStartOffset)
    }

    @Test
    fun ignoresInvalidRegexAndUnknownFrames() {
        val frames = listOf(
            frame("TIT2", textPayload(0, "Title"), 3),
            frame("PRIV", byteArrayOf(1, 2, 3, 4), 3),
            frame("TXXX", textPayload(0, "desc\u0000value"), 3)
        )
        val tag = buildTag(3, frames)
        val tags = Id3v2TagReader.read(tag)
        assertNotNull(tags)
        tags!!
        assertEquals("Title", tags.title)
        assertFalse(tags.hasArtwork)
    }

    @Test
    fun returnsNullWhenNoId3Header() {
        assertNull(Id3v2TagReader.read("plain audio bytes".toByteArray()))
    }

    @Test
    fun decodesLegacyEncodingZeroShiftJisWithSafeCharsetDecoder() {
        val sjis = "夜に駆ける".toByteArray(Charset.forName("Windows-31J"))
        val frames = listOf(frame("TIT2", byteArrayOf(0) + sjis, 3))
        val tags = Id3v2TagReader.read(buildTag(3, frames))
        assertNotNull(tags)
        assertEquals("夜に駆ける", tags!!.title)
    }

    private fun textPayload(encoding: Int, text: String): ByteArray {
        val body = when (encoding) {
            1 -> byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
            2 -> text.toByteArray(Charsets.UTF_16BE)
            3 -> text.toByteArray(Charsets.UTF_8)
            else -> text.toByteArray(Charsets.ISO_8859_1)
        }
        return byteArrayOf(encoding.toByte()) + body
    }

    private fun lyricsPayload(
        encoding: Int,
        language: String,
        descriptor: String,
        text: String
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(encoding)
        out.write(language.toByteArray(Charsets.ISO_8859_1))
        if (encoding == 1 || encoding == 2) {
            out.write(
                descriptor.toByteArray(
                    if (encoding ==
                        1
                    ) {
                        Charsets.UTF_16LE
                    } else {
                        Charsets.UTF_16BE
                    }
                )
            )
            out.write(byteArrayOf(0, 0))
            out.write(text.toByteArray(if (encoding == 1) Charsets.UTF_16LE else Charsets.UTF_16BE))
        } else {
            out.write(descriptor.toByteArray(Charsets.ISO_8859_1))
            out.write(0)
            out.write(text.toByteArray(Charsets.UTF_8))
        }
        return out.toByteArray()
    }

    private fun apicPayload(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0)
        out.write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
        out.write(0)
        out.write(0x03)
        out.write(0)
        out.write(byteArrayOf(1, 2, 3, 4))
        return out.toByteArray()
    }

    private fun frame(id: String, payload: ByteArray, major: Int): ByteArray {
        val header = ByteArray(10)
        id.toByteArray(Charsets.ISO_8859_1).copyInto(header, 0)
        val sizeBytes = if (major == 4) synchsafe(payload.size) else intBE(payload.size)
        sizeBytes.copyInto(header, 4)
        return header + payload
    }

    private fun buildTag(major: Int, frames: List<ByteArray>, flags: Int = 0): ByteArray {
        val body = frames.fold(ByteArray(0)) { acc, bytes -> acc + bytes }
        val header = ByteArray(10)
        header[0] = 'I'.code.toByte()
        header[1] = 'D'.code.toByte()
        header[2] = '3'.code.toByte()
        header[3] = major.toByte()
        header[4] = 0
        header[5] = flags.toByte()
        synchsafe(body.size).copyInto(header, 6)
        return header + body
    }

    private fun synchsafe(value: Int): ByteArray = byteArrayOf(
        ((value ushr 21) and 0x7F).toByte(),
        ((value ushr 14) and 0x7F).toByte(),
        ((value ushr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte()
    )

    private fun intBE(value: Int): ByteArray = byteArrayOf(
        ((value ushr 24) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte()
    )

    private fun unsynchronise(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (byte in data) {
            out.write(byte.toInt() and 0xFF)
            if ((byte.toInt() and 0xFF) == 0xFF) out.write(0)
        }
        return out.toByteArray()
    }
}
