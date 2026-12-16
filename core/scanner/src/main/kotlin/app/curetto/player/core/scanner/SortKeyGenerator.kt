package app.curetto.player.core.scanner

import java.text.Normalizer
import java.util.Locale

/**
 * Builds a case-folded sort key. Explicit TAG sort fields (TITLESORT / TSOP) win; otherwise the
 * caller supplies a transliteration function (the Android implementation lives in
 * [IcuTransliterator]) so the fallback normalization itself stays pure JVM code.
 */
object SortKeyGenerator {
    private val WHITESPACE = Regex("\\s+")
    private val COMBINING_MARKS = Regex("\\p{M}+")

    fun generate(title: String, titleSort: String?, transliterate: (String) -> String): String {
        val explicit = normalize(titleSort.orEmpty())
        if (explicit.isNotEmpty()) return explicit
        return normalize(transliterate(title))
    }

    fun fallbackSortKey(title: String): String = normalize(title)

    fun normalize(value: String): String {
        if (value.isEmpty()) return ""
        val decomposed = Normalizer.normalize(value, Normalizer.Form.NFKD)
        val withoutMarks = decomposed.replace(COMBINING_MARKS, "")
        return withoutMarks.lowercase(Locale.ROOT).replace(WHITESPACE, " ").trim()
    }
}
