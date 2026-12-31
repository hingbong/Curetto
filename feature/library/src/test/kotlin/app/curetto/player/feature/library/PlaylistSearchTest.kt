package app.curetto.player.feature.library

import app.curetto.player.core.model.PlaylistSummary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PlaylistSearchTest {
    private val playlists = listOf("ソラ", "Cafe", "ｿﾗ", "ソラ").mapIndexed { index, name ->
        PlaylistSummary(index.toLong(), index.toString(), name, 0, null, 0L)
    }

    @Test
    fun matchesKanaAndKeepsDuplicateNamesInSourceOrder() = runBlocking {
        val matches = matchingPlaylists(playlists, " そら ")
        assertEquals(listOf(0L, 2L, 3L), matches.map { it.id })
    }

    @Test
    fun trimsAndFoldsCaseAndWidth() = runBlocking {
        assertEquals(listOf(playlists[1]), matchingPlaylists(playlists, " ＡＦＥ "))
        assertEquals(emptyList<PlaylistSummary>(), matchingPlaylists(playlists, "x"))
        assertSame(playlists, matchingPlaylists(playlists, "  "))
    }
}
