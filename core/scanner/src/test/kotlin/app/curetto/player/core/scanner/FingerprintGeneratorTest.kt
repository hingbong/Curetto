package app.curetto.player.core.scanner

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FingerprintGeneratorTest {
    @Test
    fun fingerprintIsStableWhenOnlyLeadingTagsChange() {
        val audio = ByteArray(40_000) { ((it * 31 + 7) and 0xFF).toByte() }
        val prefixA = ByteArray(100) { 1 }
        val prefixB = ByteArray(700) { 2 }
        val fileA = prefixA + audio
        val fileB = prefixB + audio
        val fingerprintA = generate(fileA, prefixA.size.toLong(), fileA.size.toLong())
        val fingerprintB = generate(fileB, prefixB.size.toLong(), fileB.size.toLong())
        assertEquals(fingerprintA, fingerprintB)
        assertTrue(fingerprintA.startsWith("audio_sha256:"))
        assertEquals("audio_sha256:".length + 64, fingerprintA.length)
    }

    @Test
    fun fingerprintIsDeterministicForSmallAudio() {
        val file = ByteArray(1000) { (it and 0xFF).toByte() }
        val first = generate(file, 0L, file.size.toLong())
        val second = generate(file, 0L, file.size.toLong())
        assertEquals(first, second)
        assertTrue(first.startsWith("audio_sha256:"))
    }

    @Test
    fun fingerprintChangesWithAudioMetadata() {
        val file = ByteArray(30_000) { (it and 0xFF).toByte() }
        val base = generate(file, 0L, file.size.toLong(), sampleRate = 44100, bitDepth = 16)
        val differentRate =
            generate(file, 0L, file.size.toLong(), sampleRate = 48000, bitDepth = 16)
        val differentDepth =
            generate(file, 0L, file.size.toLong(), sampleRate = 44100, bitDepth = 24)
        val differentDuration = FingerprintGenerator.generate(
            ByteArrayInputStream(file),
            file.size.toLong(),
            0L,
            file.size.toLong(),
            44100,
            16,
            9000L
        )
        assertNotEquals(base, differentRate)
        assertNotEquals(base, differentDepth)
        assertNotEquals(base, differentDuration)
    }

    @Test
    fun fallbackIdentifierIsDeterministicAndMarked() {
        val first = FingerprintGenerator.fallbackIdentifier("song.flac", 1234L, 5000L)
        val second = FingerprintGenerator.fallbackIdentifier("song.flac", 1234L, 5000L)
        assertEquals(first, second)
        assertTrue(FingerprintGenerator.isFallback(first))
        assertTrue(first.startsWith("fallback_sha256:"))
    }

    private fun generate(
        file: ByteArray,
        start: Long,
        end: Long,
        sampleRate: Int = 44100,
        bitDepth: Int = 16
    ): String = FingerprintGenerator.generate(
        ByteArrayInputStream(file),
        file.size.toLong(),
        start,
        end,
        sampleRate,
        bitDepth,
        5000L
    )
}
