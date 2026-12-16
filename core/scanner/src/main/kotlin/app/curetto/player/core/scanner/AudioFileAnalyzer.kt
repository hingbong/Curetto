package app.curetto.player.core.scanner

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class AnalyzedAudio(val tags: AudioTags, val fingerprint: String)

/**
 * Opens the content URI of a media file (never a raw file path), parses tags with the pure
 * Kotlin [TagExtractor] and produces the track fingerprint. The stream is opened twice: once for
 * the tag head and once for the audio-frame slices, so a bad tag can never break fingerprinting
 * of an otherwise readable file.
 */
@Singleton
class AudioFileAnalyzer @Inject constructor(@ApplicationContext private val context: Context) {
    fun analyze(
        contentUri: String,
        fileName: String,
        fileSize: Long,
        fallbackDurationMs: Long
    ): AnalyzedAudio {
        val uri = runCatching { Uri.parse(contentUri) }.getOrNull()
        if (uri == null) {
            return AnalyzedAudio(
                tags = AudioTags(),
                fingerprint = FingerprintGenerator.fallbackIdentifier(
                    fileName,
                    fileSize,
                    fallbackDurationMs
                )
            )
        }
        val tags = readTags(uri, fileName, fileSize)
        val fingerprint = tags.fingerprint?.takeIf { it.isNotEmpty() }
            ?: readFingerprint(uri, fileSize, tags, fallbackDurationMs)
            ?: FingerprintGenerator.fallbackIdentifier(fileName, fileSize, fallbackDurationMs)
        return AnalyzedAudio(tags = tags, fingerprint = fingerprint)
    }

    private fun readTags(uri: Uri, fileName: String, fileSize: Long): AudioTags = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            TagExtractor.extract(input, fileName, fileSize)
        } ?: AudioTags()
    } catch (e: Exception) {
        AudioTags()
    }

    private fun readFingerprint(
        uri: Uri,
        fileSize: Long,
        tags: AudioTags,
        fallbackDurationMs: Long
    ): String? = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val durationMs = if (tags.durationMs > 0L) tags.durationMs else fallbackDurationMs
            FingerprintGenerator.generate(
                input = input,
                fileSize = fileSize,
                audioStartOffset = tags.audioStartOffset,
                audioEndOffset = tags.audioEndOffset ?: fileSize,
                sampleRate = tags.sampleRate,
                bitDepth = tags.bitDepth,
                durationMs = durationMs
            )
        }
    } catch (e: Exception) {
        null
    }
}
