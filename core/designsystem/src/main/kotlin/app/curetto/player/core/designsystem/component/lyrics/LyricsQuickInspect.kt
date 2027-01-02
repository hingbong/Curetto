package app.curetto.player.core.designsystem.component.lyrics

import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LyricsFileFormat

private val TTML_ROOT_REGEX =
    Regex("""<(?:[a-zA-Z0-9_.-]+:)?tt(?:\s|>|/)""", RegexOption.IGNORE_CASE)
private val TTML_BEGIN_REGEX = Regex("""\bbegin\s*=\s*["']""", RegexOption.IGNORE_CASE)
private val TTML_P_OPEN_REGEX =
    Regex("""<(?:[a-zA-Z0-9_.-]+:)?p(?:\s[^>]*)?>""", RegexOption.IGNORE_CASE)
private val TTML_TRANSLATION_REGEX =
    Regex("""role\s*=\s*["']x-translation["']""", RegexOption.IGNORE_CASE)
private val TTML_ROMAN_REGEX =
    Regex("""role\s*=\s*["']x-roman["']""", RegexOption.IGNORE_CASE)
private val LRC_TIMESTAMP_REGEX = Regex(
    """\[(?:\d{1,2}:\d{1,2}:\d{1,2}\.\d{1,3}|\d{1,3}:\d{2}(?:[.:]\d{1,3})?)]"""
)
private val LRC_METADATA_REGEX = Regex("""^\[[a-zA-Z#]+:[^\]]*]$""")

/**
 * Lightweight, non-blocking lyrics preview inspection for the editor dialog. Plain text defaults
 * to [LyricsFileFormat.LRC] while XML/TTML markup resolves to [LyricsFileFormat.TTML].
 */
fun quickInspectRawLyrics(rawText: String, originalFileName: String): ImportedLyricsPreview {
    val cleaned = rawText.removePrefix("\uFEFF").trimStart()
    val isTtml = cleaned.startsWith("<?xml", ignoreCase = true) ||
        TTML_ROOT_REGEX.containsMatchIn(cleaned)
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
    val hasTranslation = isTtml && TTML_TRANSLATION_REGEX.containsMatchIn(rawText)
    val hasTransliteration = isTtml && TTML_ROMAN_REGEX.containsMatchIn(rawText)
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
