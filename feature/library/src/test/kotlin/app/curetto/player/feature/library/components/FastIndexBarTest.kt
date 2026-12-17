package app.curetto.player.feature.library.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FastIndexBarTest {
    @Test
    fun returnsSectionsUnchangedWhenSlotsCoverEverySection() {
        val sections = listOf("A", "B", "C")

        assertSame(sections, thinnedSections(sections, 3))
        assertSame(sections, thinnedSections(sections, 10))
        assertEquals(emptyList<String>(), thinnedSections(emptyList(), 5))
    }

    @Test
    fun keepsFirstLastAndScriptBoundariesWhileThinningMiddleSlots() {
        val sections = listOf("A", "B", "ア", "カ", "한", "漢", "#")

        val thinned = thinnedSections(sections, 6)

        assertEquals(listOf("A", "·", "ア", "한", "漢", "#"), thinned)
    }
}
