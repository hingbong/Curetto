package app.curetto.player.feature.library

import app.curetto.player.core.model.JapaneseSortText
import app.curetto.player.core.model.PlaylistSummary
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun matchingPlaylists(
    playlists: List<PlaylistSummary>,
    query: String
): List<PlaylistSummary> {
    val search = query.trim()
    if (search.isEmpty()) return playlists
    val folded = JapaneseSortText.foldForKanaSearch(search)
    val context = currentCoroutineContext()
    return playlists.filter { playlist ->
        context.ensureActive()
        JapaneseSortText.containsKanaInsensitive(playlist.name, search, folded)
    }
}
