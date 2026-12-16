package app.curetto.player.core.scanner

import java.util.Locale

/**
 * Bracket-depth aware artist credit splitter for Japanese libraries.
 *
 * Only separators at nesting depth 0 are split points, so bracketed member lists such as
 * `QU4RTZ (相良茉優、鬼頭明里)` stay intact. Known group names (22/7, Aqours, 虹ヶ咲, ...) and
 * numeric fractions are protected from slash and middle-dot splitting.
 */
object ArtistSplitter {
    private const val OPEN_BRACKETS = "([{（［｛【「『〈《"
    private const val CLOSE_BRACKETS = ")]}）］｝】」』〉》"
    private const val SEPARATOR_CHARS = ",、;；・/／，"
    private val FRACTION_PATTERN = Regex("^\\d+\\s*[/／]\\s*\\d+$")
    private val PROTECTED_GROUP_NAMES = setOf(
        "22/7",
        "22／7",
        "aqours",
        "虹ヶ咲",
        "虹ヶ咲学園スクールアイドル同好会",
        "aqours・虹ヶ咲",
        "μ's",
        "liella!",
        "qu4rtz",
        "azalea",
        "cyaron",
        "guilty kiss",
        "saint snow",
        "saint aqours snow",
        "スリーズブーケ",
        "dollchestra",
        "みらくらぱーく!"
    )

    fun split(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val text = raw.trim()
        if (isProtectedWhole(text)) return listOf(text)
        val segments = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        for (index in text.indices) {
            val char = text[index]
            when {
                char in OPEN_BRACKETS -> {
                    depth++
                    current.append(char)
                }
                char in CLOSE_BRACKETS -> {
                    if (depth > 0) depth--
                    current.append(char)
                }
                depth == 0 && char in SEPARATOR_CHARS && !isProtectedSeparator(text, index) -> {
                    flush(current, segments)
                }
                else -> current.append(char)
            }
        }
        flush(current, segments)
        return segments.distinct()
    }

    private fun isProtectedWhole(text: String): Boolean {
        val normalized = text.lowercase(Locale.ROOT)
        if (normalized in PROTECTED_GROUP_NAMES) return true
        return FRACTION_PATTERN.matches(text)
    }

    private fun isProtectedSeparator(text: String, index: Int): Boolean {
        val char = text[index]
        if (char != '/' && char != '／' && char != '・') return false
        val left = leftToken(text, index)
        val right = rightToken(text, index)
        if (char == '/' || char == '／') {
            if (left.isNotEmpty() && right.isNotEmpty() &&
                left.all { it.isDigit() } && right.all { it.isDigit() }
            ) {
                return true
            }
        }
        return left in PROTECTED_GROUP_NAMES || right in PROTECTED_GROUP_NAMES
    }

    private fun leftToken(text: String, index: Int): String {
        var start = index
        while (start > 0 && text[start - 1] !in SEPARATOR_CHARS) start--
        return text.substring(start, index).trim().lowercase(Locale.ROOT)
    }

    private fun rightToken(text: String, index: Int): String {
        var end = index + 1
        while (end < text.length && text[end] !in SEPARATOR_CHARS) end++
        return text.substring(index + 1, end).trim().lowercase(Locale.ROOT)
    }

    private fun flush(current: StringBuilder, segments: MutableList<String>) {
        val segment = current.toString().trim()
        current.setLength(0)
        if (segment.isNotEmpty()) segments.add(segment)
    }
}
