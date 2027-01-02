package app.curetto.player.feature.player

import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.embeddedLyricsFormatLabel as modelEmbeddedLyricsFormatLabel

private val LRC_TIMESTAMP_REGEX = Regex("""\[\d{1,2}:\d{2}(?:[.:]\d{1,3})?]""")
private val LRC_METADATA_REGEX = Regex("""^\[[a-zA-Z]{2,}:.*]$""")
private val TTML_BEGIN_REGEX = Regex("""\bbegin\s*=\s*["']""")
private val TTML_P_OPEN_REGEX = Regex("""<p(?:\s[^>]*)?>""", RegexOption.IGNORE_CASE)

/**
 * Returns the embedded lyrics tag label for formats parsed by the scanner, or null when the
 * format has no embedded lyrics reader.
 */
internal fun embeddedLyricsFormatLabel(format: String): String? =
    modelEmbeddedLyricsFormatLabel(format)

/**
 * Lightweight, non-blocking lyrics preview inspection for the editor dialog. Plain text defaults
 * to [LyricsFileFormat.LRC] while XML/TTML markup resolves to [LyricsFileFormat.TTML].
 */
internal fun quickInspectRawLyrics(
    rawText: String,
    originalFileName: String
): ImportedLyricsPreview {
    val trimmed = rawText.trimStart()
    val isTtml = trimmed.startsWith("<tt", ignoreCase = true) ||
        trimmed.startsWith("<?xml", ignoreCase = true) ||
        trimmed.contains("<body", ignoreCase = true)
    val suggestedFormat = if (isTtml) LyricsFileFormat.TTML else LyricsFileFormat.LRC
    val isTimed = if (isTtml) {
        TTML_BEGIN_REGEX.containsMatchIn(rawText)
    } else {
        LRC_TIMESTAMP_REGEX.containsMatchIn(rawText)
    }
    val lineCount = if (isTtml) {
        TTML_P_OPEN_REGEX.findAll(rawText).count().takeIf { it > 0 }
            ?: rawText.lineSequence().count { it.isNotBlank() }
    } else {
        rawText.lineSequence()
            .map { it.trim() }
            .count { line ->
                if (line.isEmpty() || LRC_METADATA_REGEX.matches(line)) {
                    false
                } else {
                    LRC_TIMESTAMP_REGEX.replace(line, "").isNotBlank()
                }
            }
    }
    val hasTranslation = isTtml && rawText.contains("x-translation", ignoreCase = true)
    val hasTransliteration = isTtml && rawText.contains("x-roman", ignoreCase = true)
    return ImportedLyricsPreview(
        sourceUri = "",
        originalFileName = originalFileName,
        rawText = rawText,
        suggestedFormat = suggestedFormat,
        isTimed = isTimed,
        lineCount = lineCount,
        hasTranslation = hasTranslation,
        hasTransliteration = hasTransliteration
    )
}

/** Rounds bits-per-second to kbps without Int overflow; returns 0 for non-positive inputs. */
internal fun bitrateKbps(bitRate: Int): Int =
    if (bitRate > 0) ((bitRate.toLong() + 500L) / 1000L).toInt() else 0

/** Joins a relative directory and filename, inserting a `/` separator when missing. */
internal fun joinTrackPath(relativePath: String, fileName: String): String =
    if (relativePath.isNotEmpty() && !relativePath.endsWith('/')) {
        "$relativePath/$fileName"
    } else {
        relativePath + fileName
    }
