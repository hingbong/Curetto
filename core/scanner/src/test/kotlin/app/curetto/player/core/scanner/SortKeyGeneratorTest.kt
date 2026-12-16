package app.curetto.player.core.scanner

import org.junit.Assert.assertEquals
import org.junit.Test

class SortKeyGeneratorTest {
    @Test
    fun explicitTitleSortWinsWithoutCallingTransliterator() {
        val key = SortKeyGenerator.generate("夜に駆ける", "  Yoru ni Kakeru  ") {
            throw AssertionError("transliterator must not be called")
        }
        assertEquals("yoru ni kakeru", key)
    }

    @Test
    fun fallsBackToProvidedTransliterator() {
        val key = SortKeyGenerator.generate("夜に駆ける", null) { text ->
            if (text == "夜に駆ける") "Yoru ni Kakeru" else text
        }
        assertEquals("yoru ni kakeru", key)
        val blankSort = SortKeyGenerator.generate("Title", "   ") { "Custom Key" }
        assertEquals("custom key", blankSort)
    }

    @Test
    fun pureFallbackNormalizesCaseWhitespaceAndAccents() {
        assertEquals("hello world", SortKeyGenerator.fallbackSortKey("  Hello   WORLD "))
        assertEquals("cafe", SortKeyGenerator.fallbackSortKey("café"))
        assertEquals("abc123", SortKeyGenerator.fallbackSortKey("ＡＢＣ１２３"))
        assertEquals("", SortKeyGenerator.normalize(""))
    }
}
