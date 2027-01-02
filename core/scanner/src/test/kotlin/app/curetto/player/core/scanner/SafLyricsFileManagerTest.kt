package app.curetto.player.core.scanner

import app.curetto.player.core.model.LyricsFileFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafLyricsFileManagerTest {
    @Test
    fun resolvesExactAndLongestMatchingSafTreePrefix() {
        val trees = mapOf(
            "Music/" to "content://provider/tree/primary%3AMusic",
            "Music/sync/" to "content://provider/tree/primary%3AMusic%2Fsync",
            "Music/sync/FLAC/" to "content://provider/tree/primary%3AMusic%2Fsync%2FFLAC",
            "Downloads/" to "content://provider/tree/primary%3ADownloads"
        )

        assertEquals(
            "Music/sync/" to "content://provider/tree/primary%3AMusic%2Fsync",
            resolveBestSafTree("Music/sync/", trees)
        )
        assertEquals(
            "Music/sync/FLAC/" to "content://provider/tree/primary%3AMusic%2Fsync%2FFLAC",
            resolveBestSafTree("music/sync/flac/Album/", trees)
        )
        assertEquals(
            "Music/" to "content://provider/tree/primary%3AMusic",
            resolveBestSafTree("Music/Other/", trees)
        )
    }

    @Test
    fun returnsNullWhenNoSafTreeMatchesOrPathIsInvalid() {
        val trees = mapOf(
            "Music/sync/" to "content://provider/tree/primary%3AMusic%2Fsync",
            "Empty/" to "   ",
            "../Bad/" to "content://provider/tree/bad"
        )

        assertNull(resolveBestSafTree("Podcasts/Show/", trees))
        assertNull(resolveBestSafTree("Empty/Sub/", trees))
        assertNull(resolveBestSafTree("/", trees))
        assertNull(resolveBestSafTree("   ", trees))
    }

    @Test
    fun computesRelativeSubdirectorySegments() {
        assertEquals(
            emptyList<String>(),
            relativeSubdirectorySegments("Music/sync/", "Music/sync")
        )
        assertEquals(
            listOf("Artist", "Album"),
            relativeSubdirectorySegments("Music/sync/", "Music/sync/Artist/Album/")
        )
        assertEquals(
            listOf("Sub"),
            relativeSubdirectorySegments("music/sync", "Music/Sync/Sub/")
        )
    }

    @Test
    fun returnsNullSubdirectorySegmentsWhenOutsideRootOrInvalid() {
        assertNull(relativeSubdirectorySegments("Music/sync/", "Music/other/Album/"))
        assertNull(relativeSubdirectorySegments("Music/sync/", "Music/"))
        assertNull(relativeSubdirectorySegments("/", "Music/sync/"))
        assertNull(relativeSubdirectorySegments("Music/sync/", "Music/sync/../escape/"))
    }

    @Test
    fun selectsMimeTypesToAvoidAppendingTxtExtensionForLrcAndTtml() {
        assertEquals("text/plain", mimeTypeForLyricsCreate(LyricsFileFormat.TXT))
        assertEquals("application/octet-stream", mimeTypeForLyricsCreate(LyricsFileFormat.LRC))
        assertEquals("application/octet-stream", mimeTypeForLyricsCreate(LyricsFileFormat.TTML))
    }
}
