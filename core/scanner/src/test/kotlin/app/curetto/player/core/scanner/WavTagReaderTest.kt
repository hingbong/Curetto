package app.curetto.player.core.scanner

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WavTagReaderTest {
    @Test
    fun readsFmtDataListInfoAndId3Chunk() {
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(0, 0, 0, 0))
        out.write("WAVE".toByteArray(Charsets.ISO_8859_1))
        writeChunk(out, "fmt ", fmtPayload())
        val info = ByteArrayOutputStream()
        info.write("INFO".toByteArray(Charsets.ISO_8859_1))
        writeChunk(info, "INAM", "Wav Song\u0000".toByteArray(Charsets.UTF_8))
        writeChunk(info, "IART", "Wav Artist\u0000".toByteArray(Charsets.UTF_8))
        writeChunk(info, "IPRD", "Wav Album\u0000".toByteArray(Charsets.UTF_8))
        writeChunk(info, "IGNR", "Rock\u0000".toByteArray(Charsets.UTF_8))
        writeChunk(info, "ICRD", "1999\u0000".toByteArray(Charsets.UTF_8))
        writeChunk(info, "ITRK", "5\u0000".toByteArray(Charsets.UTF_8))
        writeChunk(out, "LIST", info.toByteArray())
        writeChunk(out, "id3 ", buildId3Tag())
        val dataSize = 88200
        out.write("data".toByteArray(Charsets.ISO_8859_1))
        out.write(intLE(dataSize))
        val dataOffset = out.size().toLong()
        repeat(dataSize) { out.write(0x11) }
        val bytes = out.toByteArray()

        val tags = WavTagReader.read(bytes)
        assertNotNull(tags)
        tags!!
        assertEquals("WAV", tags.format)
        assertEquals(44100, tags.sampleRate)
        assertEquals(16, tags.bitDepth)
        assertEquals(500L, tags.durationMs)
        assertEquals(1411200, tags.bitRate)
        assertEquals("ID3 Title", tags.title)
        assertEquals("ID3 Album", tags.album)
        assertEquals(listOf("ID3 Artist"), tags.artists)
        assertEquals(2020, tags.year)
        assertEquals(listOf("Rock"), tags.genres)
        assertEquals(5, tags.trackNumber)
        assertTrue(tags.hasArtwork)
        assertEquals(dataOffset, tags.audioStartOffset)
        assertEquals(dataOffset + dataSize, tags.audioEndOffset)
        assertNull(tags.fingerprint)
    }

    @Test
    fun readsListInfoWithoutId3Chunk() {
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(0, 0, 0, 0))
        out.write("WAVE".toByteArray(Charsets.ISO_8859_1))
        writeChunk(out, "fmt ", fmtPayload())
        val info = ByteArrayOutputStream()
        info.write("INFO".toByteArray(Charsets.ISO_8859_1))
        writeChunk(info, "INAM", "Plain Song\u0000".toByteArray(Charsets.UTF_8))
        writeChunk(info, "IART", "Plain Artist\u0000".toByteArray(Charsets.UTF_8))
        writeChunk(out, "LIST", info.toByteArray())
        writeChunk(out, "data", ByteArray(44100) { 1 })
        val tags = WavTagReader.read(out.toByteArray())
        assertNotNull(tags)
        tags!!
        assertEquals("Plain Song", tags.title)
        assertEquals(listOf("Plain Artist"), tags.artists)
        assertEquals(250L, tags.durationMs)
    }

    @Test
    fun rejectsNonWaveInput() {
        assertNull(WavTagReader.read("not a riff file".toByteArray()))
    }

    private fun fmtPayload(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(shortLE(1))
        out.write(shortLE(2))
        out.write(intLE(44100))
        out.write(intLE(176400))
        out.write(shortLE(4))
        out.write(shortLE(16))
        return out.toByteArray()
    }

    private fun buildId3Tag(): ByteArray {
        val frames = ByteArrayOutputStream()
        writeFrame(frames, "TIT2", byteArrayOf(3) + "ID3 Title".toByteArray(Charsets.UTF_8))
        writeFrame(frames, "TPE1", byteArrayOf(3) + "ID3 Artist".toByteArray(Charsets.UTF_8))
        writeFrame(frames, "TALB", byteArrayOf(3) + "ID3 Album".toByteArray(Charsets.UTF_8))
        writeFrame(frames, "TDRC", byteArrayOf(3) + "2020-01-02".toByteArray(Charsets.UTF_8))
        val apic = ByteArrayOutputStream()
        apic.write(0)
        apic.write("image/png".toByteArray(Charsets.ISO_8859_1))
        apic.write(0)
        apic.write(3)
        apic.write(0)
        apic.write(byteArrayOf(9, 8, 7))
        writeFrame(frames, "APIC", apic.toByteArray())
        val body = frames.toByteArray()
        val header = ByteArray(10)
        header[0] = 'I'.code.toByte()
        header[1] = 'D'.code.toByte()
        header[2] = '3'.code.toByte()
        header[3] = 4
        synchsafe(body.size).copyInto(header, 6)
        return header + body
    }

    private fun writeFrame(out: ByteArrayOutputStream, id: String, payload: ByteArray) {
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        out.write(synchsafe(payload.size))
        out.write(0)
        out.write(0)
        out.write(payload)
    }

    private fun writeChunk(out: ByteArrayOutputStream, id: String, payload: ByteArray) {
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        out.write(intLE(payload.size))
        out.write(payload)
        if (payload.size % 2 == 1) out.write(0)
    }

    private fun shortLE(value: Int): ByteArray =
        byteArrayOf((value and 0xFF).toByte(), ((value ushr 8) and 0xFF).toByte())

    private fun intLE(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte()
    )

    private fun synchsafe(value: Int): ByteArray = byteArrayOf(
        ((value ushr 21) and 0x7F).toByte(),
        ((value ushr 14) and 0x7F).toByte(),
        ((value ushr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte()
    )
}
