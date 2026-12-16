package app.curetto.player.core.scanner

import android.icu.text.Transliterator

/**
 * Android-side transliteration of Japanese (kana, kanji) titles to Latin sort keys using the
 * platform ICU transliterators. Kept separate from [SortKeyGenerator] so the pure fallback logic
 * can be unit tested on a plain JVM without loading any `android.*` class.
 */
object IcuTransliterator {
    private const val ID = "Any-Latin; Latin-ASCII; Lower()"

    fun transliterate(text: String): String {
        if (text.isEmpty()) return text
        return try {
            Transliterator.getInstance(ID).transliterate(text) ?: text
        } catch (e: RuntimeException) {
            text
        }
    }
}
