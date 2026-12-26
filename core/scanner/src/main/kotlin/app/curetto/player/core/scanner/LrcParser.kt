package app.curetto.player.core.scanner

import app.curetto.player.core.model.LrcLine

/**
 * Parses LRC lyrics, including enhanced LRC inline word timing tags.
 *
 * Supports `[mm:ss.xx]`, `[mm:ss.xxx]` and `[mm:ss]` timestamps, several timestamps on one line,
 * and enhanced LRC inline tags such as `<00:13.54>` inside timed line content. Lines that share a
 * timestamp are merged: the first line becomes [LrcLine.primaryText], a single translated line
 * becomes [LrcLine.secondaryText], and with three or more lines a Latin-dominant line is detected
 * as [LrcLine.transliterationText] while the remaining lines are joined with newlines into
 * [LrcLine.secondaryText]. The `[offset:N]` tag shifts timestamps by N milliseconds (positive
 * values delay the line). Text without any timestamp is returned as a plain (untimed) lyric list
 * with `startTimeMs = 0`.
 */
object LrcParser {
    private val TIME_TAG = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]")
    private val OFFSET_TAG = Regex("\\[offset\\s*:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE)
    private val METADATA_TAG = Regex("^\\[[a-zA-Z#]+:[^\\]]*]$")
    private val ELRC_INLINE_TAG = Regex("<\\d{1,3}:\\d{2}(?::\\d{2})?(?:[.:]\\d{1,3})?>")

    fun parse(bytes: ByteArray): List<LrcLine> = parse(SafeCharsetDecoder.decode(bytes))

    fun parse(text: String): List<LrcLine> {
        if (text.isEmpty()) return emptyList()
        val cleaned = text.removePrefix("\uFEFF")
        val offsetMs = OFFSET_TAG.find(cleaned)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val timed = LinkedHashMap<Long, MutableList<String>>()
        val plainLines = mutableListOf<String>()
        var hasTimed = false
        for (rawLine in cleaned.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val matches = TIME_TAG.findAll(line).toList()
            if (matches.isEmpty()) {
                if (!METADATA_TAG.matches(line)) plainLines.add(line)
                continue
            }
            hasTimed = true
            val rawContent = line.substring(matches.last().range.last + 1)
            val content = ELRC_INLINE_TAG.replace(rawContent, "").trim()
            if (content.isEmpty()) continue
            for (match in matches) {
                val minutes = match.groupValues[1].toLongOrNull() ?: continue
                val seconds = match.groupValues[2].toLongOrNull() ?: continue
                val millis = parseMillis(match.groupValues[3])
                val rawTime = minutes * 60_000L + seconds * 1000L + millis
                val startTimeMs = (rawTime + offsetMs).coerceAtLeast(0L)
                timed.getOrPut(startTimeMs) { mutableListOf() }.add(content)
            }
        }
        if (!hasTimed) {
            return plainLines.map { LrcLine(startTimeMs = 0L, primaryText = it) }
        }
        return timed.entries.sortedBy { it.key }.map { (startTimeMs, texts) ->
            val primary = texts.first()
            val extras = texts.drop(1).filter { it != primary }.distinct()
            val (secondary, transliteration) = mergeText(primary, extras)
            LrcLine(
                startTimeMs = startTimeMs,
                primaryText = primary,
                secondaryText = secondary,
                transliterationText = transliteration
            )
        }
    }

    private fun mergeText(primary: String, extras: List<String>): Pair<String?, String?> {
        if (extras.isEmpty()) return null to null
        if (extras.size == 1) return extras[0] to null
        val primaryIsLatin = looksLikeTransliteration(primary)
        val hasLatinExtra = extras.any { looksLikeTransliteration(it) }
        if (primaryIsLatin && !hasLatinExtra) {
            return extras.joinToString("\n").takeIf { it.isNotBlank() } to null
        }
        val transliterationIndex = when {
            looksLikeTransliteration(extras[0]) -> 0
            looksLikeTransliteration(extras[1]) -> 1
            else -> -1
        }
        if (transliterationIndex < 0) {
            return extras.joinToString("\n").takeIf { it.isNotBlank() } to null
        }
        val transliteration = extras[transliterationIndex]
        val remaining = extras.filterIndexed { index, _ -> index != transliterationIndex }
        val secondary = remaining.joinToString("\n").takeIf { it.isNotBlank() }
        return secondary to transliteration
    }

    private fun parseMillis(fraction: String): Long {
        if (fraction.isEmpty()) return 0L
        val digits = fraction.take(3)
        val value = digits.toLongOrNull() ?: return 0L
        return when (digits.length) {
            1 -> value * 100L
            2 -> value * 10L
            else -> value
        }
    }

    internal fun looksLikeTransliteration(text: String): Boolean = isLatinDominant(text)
}

/**
 * Returns true when [text] is dominated by Latin letters, which is how romanized lyric lines are
 * recognized among three or more lines sharing an LRC timestamp. Whitespace, digits, punctuation
 * and note symbols are ignored; a stray CJK character is tolerated while the Latin share stays at
 * or above 70%.
 */
internal fun looksLikeTransliteration(text: String): Boolean = isLatinDominant(text)

private fun isLatinDominant(text: String): Boolean {
    var latinCount = 0
    var cjkCount = 0
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        when (Character.UnicodeScript.of(codePoint)) {
            Character.UnicodeScript.LATIN -> latinCount++
            Character.UnicodeScript.HAN -> cjkCount++
            Character.UnicodeScript.HIRAGANA -> cjkCount++
            Character.UnicodeScript.KATAKANA -> cjkCount++
            Character.UnicodeScript.HANGUL -> cjkCount++
            else -> Unit
        }
        index += Character.charCount(codePoint)
    }
    if (latinCount == 0) return false
    return latinCount.toFloat() / (latinCount + cjkCount) >= 0.70f
}
