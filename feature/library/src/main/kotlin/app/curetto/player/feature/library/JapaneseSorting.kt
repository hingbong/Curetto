package app.curetto.player.feature.library

import app.curetto.player.core.model.JapaneseSortText

/** Japanese-primary ordering shared by the library lists, sections and alphabet index. */
internal object JapaneseSorting {
    fun sectionKey(sortKey: String?): String = JapaneseSortText.sectionKey(sortKey)
}
