package app.curetto.player.core.designsystem.component.lyrics

import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LyricsFileFormat

private val TTML_OPENING_TAG_REGEX =
    Regex("""^<(?:[a-zA-Z0-9_.-]+:)?(?:tt|body|div)(?:\s|>|/)""", RegexOption.IGNORE_CASE)
private val TTML_BEGIN_REGEX = Regex("""<[^<>]*\bbegin\s*=\s*["']""", RegexOption.IGNORE_CASE)
private val TTML_P_OPEN_REGEX =
    Regex("""<(?:[a-zA-Z0-9_.-]+:)?p(?:\s[^<>]*)?>""", RegexOption.IGNORE_CASE)
private val TTML_TRANSLATION_REGEX =
    Regex("""role\s*=\s*["']x-translation["']""", RegexOption.IGNORE_CASE)
private val TTML_ROMAN_REGEX =
    Regex("""role\s*=\s*["']x-roman["']""", RegexOption.IGNORE_CASE)
private val LRC_TIMESTAMP_REGEX = Regex(
    """\[(?:\d{1,2}:\d{1,2}:\d{1,2}\.\d{1,3}|\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?)]"""
)
private val LRC_METADATA_REGEX = Regex("""^\[[a-zA-Z#]+:[^\]]*]$""")

/**
 * Lightweight, non-blocking lyrics preview inspection for the editor dialog. Plain text defaults
 * to [LyricsFileFormat.LRC] while XML/TTML markup resolves to [LyricsFileFormat.TTML].
 */
fun quickInspectRawLyrics(rawText: String, originalFileName: String): ImportedLyricsPreview {
    val cleaned = rawText.dropWhile { it == '\uFEFF' || it.isWhitespace() }
    val isTtml = cleaned.startsWith("<?xml", ignoreCase = true) ||
        cleaned.startsWith("<!--") ||
        TTML_OPENING_TAG_REGEX.containsMatchIn(cleaned)
    val suggestedFormat = if (isTtml) LyricsFileFormat.TTML else LyricsFileFormat.LRC
    val ttmlWithoutComments = if (isTtml) stripXmlComments(rawText) else ""
    val isTimed = if (isTtml) {
        TTML_BEGIN_REGEX.containsMatchIn(ttmlWithoutComments)
    } else {
        LRC_TIMESTAMP_REGEX.containsMatchIn(rawText)
    }
    val lineCount = if (isTtml) {
        TTML_P_OPEN_REGEX.findAll(ttmlWithoutComments).count().takeIf { it > 0 }
            ?: ttmlWithoutComments.lineSequence().count { it.isNotBlank() }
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
    val hasTranslation = isTtml && TTML_TRANSLATION_REGEX.containsMatchIn(ttmlWithoutComments)
    val hasTransliteration = isTtml && TTML_ROMAN_REGEX.containsMatchIn(ttmlWithoutComments)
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

internal fun stripXmlComments(input: String): String {
    val firstStart = input.indexOf("<!--")
    if (firstStart < 0) return input
    val sb = StringBuilder(input.length)
    var pos = 0
    var start = firstStart
    while (start >= 0) {
        val end = input.indexOf("-->", start + 4)
        if (end < 0) {
            sb.append(input, pos, input.length)
            return sb.toString()
        }
        sb.append(input, pos, start)
        pos = end + 3
        start = input.indexOf("<!--", pos)
    }
    if (pos < input.length) {
        sb.append(input, pos, input.length)
    }
    return sb.toString()
}
