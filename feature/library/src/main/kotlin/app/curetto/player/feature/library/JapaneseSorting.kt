package app.curetto.player.feature.library

import android.icu.text.Collator
import app.curetto.player.core.model.JapaneseSortText
import java.util.Locale

/** Japanese-primary ordering shared by the library lists, sections and alphabet index. */
internal object JapaneseSorting {
    private val collator: ThreadLocal<Collator> = ThreadLocal.withInitial {
        Collator.getInstance(Locale.JAPANESE).apply {
            strength = Collator.PRIMARY
        }
    }
    private val fallbackCollator: ThreadLocal<java.text.Collator> = ThreadLocal.withInitial {
        java.text.Collator.getInstance(Locale.JAPANESE).apply {
            strength = java.text.Collator.PRIMARY
        }
    }

    fun sectionKey(sortKey: String?): String = JapaneseSortText.sectionKey(sortKey)

    fun compareNames(left: String, right: String): Int {
        val leftKey = JapaneseSortText.localSortKey(left)
        val rightKey = JapaneseSortText.localSortKey(right)
        val leftCategory = JapaneseSortText.sortCategory(leftKey)
        val rightCategory = JapaneseSortText.sortCategory(rightKey)
        if (leftCategory != rightCategory) return leftCategory.compareTo(rightCategory)
        return try {
            collator.get().compare(left, right)
        } catch (e: RuntimeException) {
            fallbackCollator.get().compare(left, right)
        } catch (e: LinkageError) {
            fallbackCollator.get().compare(left, right)
        }
    }
}
