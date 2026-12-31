package app.curetto.player.core.scanner

import app.curetto.player.core.database.entity.PlaylistTrackEntity
import app.curetto.player.core.model.PlaylistEntry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistSnapshotTest {
    @Test
    fun rejectsEditsAfterAReorderOrRemoval() {
        val shown = listOf("A", "B", "A").mapIndexed { index, name ->
            PlaylistEntry(index, name, "", name, "", null)
        }
        val stored = shown.map {
            PlaylistTrackEntity(1L, it.position, it.trackFingerprint, "", it.titleSnapshot, "")
        }
        assertTrue(stored.matchesPlaylist(shown))
        assertFalse(stored.dropLast(1).matchesPlaylist(shown))
        val reordered = listOf(
            stored[0],
            stored[2].copy(position = 1),
            stored[1].copy(position = 2)
        )
        assertFalse(reordered.matchesPlaylist(shown))
        assertFalse(stored.map { it.copy(titleSnapshot = "New title") }.matchesPlaylist(shown))
    }
}
