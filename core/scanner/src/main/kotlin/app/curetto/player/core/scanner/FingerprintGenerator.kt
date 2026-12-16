package app.curetto.player.core.scanner

import java.io.InputStream
import java.security.MessageDigest

/**
 * Generates a stable SHA-256 identifier from the raw audio frames of a file, independent of
 * file name, directory and metadata. The hash input is: first 8 KiB of audio frames, 8 KiB
 * starting at the middle of the audio frames, then sampleRate, bitDepth and durationMs.
 *
 * The audio frame range is supplied by the tag readers ([AudioTags.audioStartOffset] and
 * [AudioTags.audioEndOffset]) so tag edits never affect the result.
 */
object FingerprintGenerator {
    const val SLICE_SIZE: Int = 8192

    private const val FALLBACK_PREFIX = "fallback_sha256:"
    private val AUDIO_PREFIX = "audio_sha256:".toByteArray(Charsets.UTF_8)
    private val SEPARATOR = byteArrayOf(0x1F)

    fun generate(
        input: InputStream,
        fileSize: Long,
        audioStartOffset: Long,
        audioEndOffset: Long,
        sampleRate: Int,
        bitDepth: Int,
        durationMs: Long
    ): String {
        val start = audioStartOffset.coerceAtLeast(0L)
        val end = if (audioEndOffset > start) audioEndOffset else maxOf(fileSize, start)
        val audioLength = (end - start).coerceAtLeast(0L)
        ByteStreams.skipFully(input, start)
        val first = ByteStreams.readUpTo(input, SLICE_SIZE)
        val middleOffset = start + audioLength / 2L
        val middle: ByteArray = if (middleOffset < start + first.size) {
            val relative = (middleOffset - start).toInt().coerceIn(0, first.size)
            val available = first.size - relative
            first.copyOfRange(relative, relative + minOf(SLICE_SIZE, available))
        } else {
            val consumed = start + first.size
            ByteStreams.skipFully(input, middleOffset - consumed)
            ByteStreams.readUpTo(input, SLICE_SIZE)
        }
        return hashSlices(first, middle, sampleRate, bitDepth, durationMs)
    }

    fun hashSlices(
        first: ByteArray,
        middle: ByteArray,
        sampleRate: Int,
        bitDepth: Int,
        durationMs: Long
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(AUDIO_PREFIX)
        digest.update(first)
        digest.update(SEPARATOR)
        digest.update(middle)
        digest.update(SEPARATOR)
        val metadata = "$sampleRate|$bitDepth|$durationMs".toByteArray(Charsets.UTF_8)
        digest.update(metadata)
        return "audio_sha256:" + ByteOps.toHex(digest.digest())
    }

    /**
     * Last-resort identifier for a file that could not be opened at all. It is deterministic for
     * the same file name/size/duration on a device; the next scan retries the real hash when the
     * track is revisited.
     */
    fun fallbackIdentifier(fileName: String, sizeBytes: Long, durationMs: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("$fileName|$sizeBytes|$durationMs".toByteArray(Charsets.UTF_8))
        return FALLBACK_PREFIX + ByteOps.toHex(digest.digest())
    }

    fun isFallback(fingerprint: String): Boolean = fingerprint.startsWith(FALLBACK_PREFIX)
}
