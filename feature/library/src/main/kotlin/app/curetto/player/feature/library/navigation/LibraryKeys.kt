package app.curetto.player.feature.library.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
data class AlbumDetailKey(val albumKey: String) : NavKey

@Serializable
data class ArtistDetailKey(val artistName: String) : NavKey

@Serializable
data class FolderDetailKey(val relativePath: String) : NavKey

@Serializable
data class PlaylistDetailKey(val playlistId: Long) : NavKey
