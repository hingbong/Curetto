package app.curetto.player.core.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlbumKeyNormalizerTest {
    @Test
    fun normalizesAlbumName() {
        assertEquals("best album", AlbumKeyNormalizer.normalize("  Best   Album "))
        assertEquals("best", AlbumKeyNormalizer.normalize("ＢＥＳＴ"))
        assertEquals("", AlbumKeyNormalizer.normalize("   "))
    }

    @Test
    fun usesPrimaryAlbumArtistWhenPresent() {
        assertEquals(
            "best album::Aqours",
            AlbumKeyNormalizer.albumKey("Best Album", listOf("Aqours"), "Music/sync/Best/")
        )
        assertEquals(
            "best album::Aqours",
            AlbumKeyNormalizer.albumKey("Best Album", listOf("", " Aqours "), "Music/sync/Best/")
        )
    }

    @Test
    fun fallsBackToRelativePathForCompilationsWithoutAlbumArtist() {
        assertEquals(
            "voice collection::Music/sync/Comp",
            AlbumKeyNormalizer.albumKey("Voice Collection", emptyList(), "Music/sync/Comp/")
        )
        assertEquals(
            "voice collection::Music/sync/Other",
            AlbumKeyNormalizer.albumKey("Voice Collection", emptyList(), "Music/sync/Other")
        )
    }

    @Test
    fun primaryAlbumArtistSkipsBlankValues() {
        assertEquals(
            "Aqours",
            AlbumKeyNormalizer.primaryAlbumArtist(listOf("  ", "Aqours", "Other"))
        )
        assertNull(AlbumKeyNormalizer.primaryAlbumArtist(emptyList()))
    }
}
