package app.curetto.player.core.model

import java.text.Normalizer
import java.util.Locale

/**
 * Pure-Kotlin Japanese sort-key helpers shared by the scanner and UI layers.
 *
 * Kanji titles cannot be read without a dictionary or an external AI reading, so they return a
 * null local sort key and fall into the fallback section. Hiragana-only titles are converted to
 * full-width katakana with a direct code-point offset (no transliteration or pinyin guessing).
 */
object JapaneseSortText {
    private val WHITESPACE = Regex("\\s+")
    private val COMBINING_MARKS = Regex("\\p{M}+")

    const val SECTION_KANJI = "漢"
    const val SECTION_HANGUL = "한"
    const val SECTION_OTHER = "#"

    const val CATEGORY_LATIN = 0
    const val CATEGORY_KANA = 1
    const val CATEGORY_HANGUL = 2
    const val CATEGORY_KANJI = 3
    const val CATEGORY_OTHER = 4

    fun containsKanji(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN) {
                return true
            }
            index += Character.charCount(codePoint)
        }
        return false
    }

    fun containsHiragana(text: String): Boolean = text.any { it in '\u3041'..'\u3096' }

    fun hiraganaToKatakana(text: String): String = buildString(text.length) {
        for (char in text) {
            append(if (char in '\u3041'..'\u3096') (char.code + 0x60).toChar() else char)
        }
    }

    /** Returns null when the title contains kanji and therefore needs an external reading. */
    fun localSortKey(title: String): String? {
        if (title.isEmpty()) return ""
        if (containsKanji(title)) return null
        if (containsHiragana(title)) return normalizeKey(hiraganaToKatakana(title))
        return normalizeLatin(title)
    }

    /** Normalizes an explicit sort key while preserving kana and voiced-sound marks. */
    fun normalizeKey(value: String?): String? {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return WHITESPACE.replace(trimmed, " ").lowercase(Locale.ROOT)
    }

    /**
     * Normalizes an explicit AI/manual reading key and folds hiragana readings to full-width
     * katakana so kana sort keys share one canonical form.
     */
    fun normalizeReadingKey(value: String?): String? {
        val normalized = normalizeKey(value) ?: return null
        if (!containsHiragana(normalized)) return normalized
        return normalizeKey(hiraganaToKatakana(normalized))
    }

    /** Case-folded, accent-stripped normalization for Latin-only local keys. */
    fun normalizeLatin(value: String): String {
        if (value.isEmpty()) return ""
        val decomposed = Normalizer.normalize(value, Normalizer.Form.NFKD)
        val withoutMarks = decomposed.replace(COMBINING_MARKS, "")
        return withoutMarks.lowercase(Locale.ROOT).replace(WHITESPACE, " ").trim()
    }

    /**
     * Final ordering rank: A-Z, kana (voiced marks folded into their base row), unresolved
     * kanji fallback, then digits/symbols.
     */
    fun sortCategory(sortKey: String?): Int {
        if (sortKey == null) return CATEGORY_KANJI
        val trimmed = sortKey.trim()
        if (trimmed.isEmpty()) return CATEGORY_KANJI
        val first = leadingCodePoint(trimmed) ?: return CATEGORY_KANJI
        val upper = Character.toUpperCase(first)
        if (upper in 'A'.code..'Z'.code) return CATEGORY_LATIN
        val kana = toKatakanaCodePoint(first)
        if (kana in 0x30A1..0x30F6) return CATEGORY_KANA
        if (isHangul(first)) return CATEGORY_HANGUL
        if (Character.UnicodeScript.of(first) == Character.UnicodeScript.HAN) {
            return CATEGORY_KANJI
        }
        return CATEGORY_OTHER
    }

    /** Section label used by the alphabet index: A-Z, あ/か/さ/..., 漢 or #. */
    fun sectionKey(sortKey: String?): String {
        if (sortKey == null) return SECTION_KANJI
        val trimmed = sortKey.trim()
        if (trimmed.isEmpty()) return SECTION_KANJI
        val first = leadingCodePoint(trimmed) ?: return SECTION_KANJI
        val upper = Character.toUpperCase(first)
        if (upper in 'A'.code..'Z'.code) return upper.toChar().toString()
        val kana = toKatakanaCodePoint(first)
        if (kana in 0x30A1..0x30F6) return kanaSection(kana.toChar())
        if (isHangul(first)) return SECTION_HANGUL
        if (Character.UnicodeScript.of(first) == Character.UnicodeScript.HAN) {
            return SECTION_KANJI
        }
        return SECTION_OTHER
    }

    private fun isHangul(codePoint: Int): Boolean {
        val block = Character.UnicodeBlock.of(codePoint)
        return block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
            block == Character.UnicodeBlock.HANGUL_JAMO ||
            block == Character.UnicodeBlock.HANGUL_COMPATIBILITY_JAMO
    }

    private fun leadingCodePoint(text: String): Int? {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKD)
        if (normalized.isEmpty()) return null
        return normalized.codePointAt(0)
    }

    private fun toKatakanaCodePoint(codePoint: Int): Int =
        if (codePoint in 0x3041..0x3096) codePoint + 0x60 else codePoint

    private fun kanaSection(kana: Char): String {
        val base = when (kana) {
            'ァ' -> 'ア'
            'ィ' -> 'イ'
            'ゥ' -> 'ウ'
            'ェ' -> 'エ'
            'ォ' -> 'オ'
            'ッ' -> 'ツ'
            'ャ' -> 'ヤ'
            'ュ' -> 'ユ'
            'ョ' -> 'ヨ'
            'ヮ' -> 'ワ'
            'ヵ' -> 'カ'
            'ヶ' -> 'ケ'
            'ヴ' -> 'ウ'
            else -> kana
        }
        return when (base) {
            in "アイウエオ" -> "あ"
            in "カキクケコ" -> "か"
            in "サシスセソ" -> "さ"
            in "タチツテト" -> "た"
            in "ナニヌネノ" -> "な"
            in "ハヒフヘホ" -> "は"
            in "マミムメモ" -> "ま"
            in "ヤユヨ" -> "や"
            in "ラリルレロ" -> "ら"
            in "ワヲン" -> "わ"
            else -> SECTION_OTHER
        }
    }
}
