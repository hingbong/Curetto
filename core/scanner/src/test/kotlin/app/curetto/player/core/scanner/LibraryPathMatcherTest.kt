package app.curetto.player.core.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryPathMatcherTest {
    @Test
    fun normalizesDirectoryPrefixes() {
        assertNull(LibraryPathMatcher.normalizeDirectoryPrefix("   "))
        assertNull(LibraryPathMatcher.normalizeDirectoryPrefix(""))
        assertEquals("", LibraryPathMatcher.normalizeDirectoryPrefix("/"))
        assertEquals("Music/sync/", LibraryPathMatcher.normalizeDirectoryPrefix("Music/sync"))
        assertEquals(
            "Music/sync/",
            LibraryPathMatcher.normalizeDirectoryPrefix(" primary:Music\\sync// ")
        )
        assertEquals(
            "Music/sync/Album/",
            LibraryPathMatcher.normalizeDirectoryPrefix("primary:Music//sync/Album/")
        )
    }

    @Test
    fun normalizesRelativePaths() {
        assertEquals("", LibraryPathMatcher.normalizeRelativePath(""))
        assertEquals("", LibraryPathMatcher.normalizeRelativePath(" / "))
        assertEquals("Music/sync/", LibraryPathMatcher.normalizeRelativePath("Music/sync"))
        assertEquals(
            "Music/sync/Album/",
            LibraryPathMatcher.normalizeRelativePath("Music\\sync\\Album")
        )
        assertEquals(
            "Music/sync/",
            LibraryPathMatcher.normalizeRelativePath("primary:Music/sync/")
        )
    }

    @Test
    fun matchesRootNestedAndCaseInsensitivePaths() {
        assertFalse(LibraryPathMatcher.matches("Music/sync/", emptyList()))
        assertTrue(LibraryPathMatcher.matches("", listOf("/")))
        assertTrue(LibraryPathMatcher.matches("Music/sync/", listOf("/")))
        assertTrue(LibraryPathMatcher.matches("Music/sync/", listOf("Music/sync")))
        assertTrue(
            LibraryPathMatcher.matches(
                "music/SYNC/Album/CD01/",
                listOf("Music/Sync/")
            )
        )
        assertTrue(
            LibraryPathMatcher.matches(
                "Music\\sync\\Album\\",
                listOf("Music/sync/")
            )
        )
        assertTrue(
            LibraryPathMatcher.matches(
                "Music/sync/Album/",
                listOf("primary:Music\\sync")
            )
        )
        assertTrue(
            LibraryPathMatcher.matches(
                "primary:Music/sync/Album/",
                listOf("Music/sync/")
            )
        )
        assertFalse(LibraryPathMatcher.matches("Music/sync2/", listOf("Music/sync")))
    }

    @Test
    fun likePatternEscapesWildcardAndEscapeCharacters() {
        assertEquals("Music/sync/%", LibraryPathMatcher.likePattern("Music/sync/"))
        assertEquals("100\\%\\_mix\\\\%", LibraryPathMatcher.likePattern("100%_mix\\"))
    }
}
