package app.curetto.player.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhitelistPathsTest {
    @Test
    fun normalizesValidPathsAndRejectsBlankRootAndDotSegments() {
        assertNull(normalizeWhitelistPath(""))
        assertNull(normalizeWhitelistPath("   "))
        assertNull(normalizeWhitelistPath("/"))
        assertNull(normalizeWhitelistPath("///"))
        assertNull(normalizeWhitelistPath("."))
        assertNull(normalizeWhitelistPath(".."))
        assertNull(normalizeWhitelistPath("Music/../sync"))
        assertNull(normalizeWhitelistPath("Music/./sync"))
        assertEquals("Music/sync/", normalizeWhitelistPath(" Music/sync/ "))
        assertEquals("Music/sync/", normalizeWhitelistPath("Music\\sync"))
        assertEquals("Music/sync/Album/", normalizeWhitelistPath("Music/sync/Album"))
    }

    @Test
    fun derivesRelativePathFromTreeDocumentId() {
        assertEquals("Music/sync/", relativePathFromTreeDocumentId("primary:Music/sync"))
        assertEquals("Music/sync/", relativePathFromTreeDocumentId("1234-5678:Music/sync"))
        assertEquals(
            "Music/sync/Album/",
            relativePathFromTreeDocumentId("primary:Music\\sync\\Album")
        )
        assertNull(relativePathFromTreeDocumentId(null))
        assertNull(relativePathFromTreeDocumentId(""))
        assertNull(relativePathFromTreeDocumentId("   "))
        assertNull(relativePathFromTreeDocumentId("primary"))
        assertNull(relativePathFromTreeDocumentId("primary:"))
        assertNull(relativePathFromTreeDocumentId("primary:Music/../sync"))
    }

    @Test
    fun appendsPathsAndSkipsNormalizedDuplicates() {
        val initial = listOf("Music/sync/")

        assertEquals(listOf("Music/sync/"), appendWhitelistPath(emptyList(), "Music/sync"))
        assertEquals(initial, appendWhitelistPath(initial, "Music/sync/"))
        assertEquals(initial, appendWhitelistPath(initial, "Music\\sync\\"))
        assertEquals(
            listOf("Music/sync/", "Podcasts/"),
            appendWhitelistPath(initial, "Podcasts")
        )
        assertEquals(initial, appendWhitelistPath(initial, "Music/../sync"))
    }
}
