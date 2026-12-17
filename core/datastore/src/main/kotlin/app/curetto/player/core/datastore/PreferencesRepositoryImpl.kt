package app.curetto.player.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.curetto.player.core.datastore.di.UserPreferencesDataStore
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.UserPreferences
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Preferences repository backed by the `user_preferences` DataStore file. */
class PreferencesRepositoryImpl @Inject constructor(
    @UserPreferencesDataStore private val dataStore: DataStore<Preferences>
) : PreferencesRepository {
    override fun observePreferences(): Flow<UserPreferences> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { preferences ->
            val trackSortField = parseTrackSortField(preferences[TRACK_SORT_FIELD])
            val albumSortField = parseAlbumSortField(preferences[ALBUM_SORT_FIELD])
            val artistSortField = parseArtistSortField(preferences[ARTIST_SORT_FIELD])
            val playlistSortField = parsePlaylistSortField(preferences[PLAYLIST_SORT_FIELD])
            UserPreferences(
                whitelistPaths = preferences[WHITELIST_PATHS]?.toList()
                    ?: DEFAULT_WHITELIST_PATHS,
                audioOffloading = preferences[AUDIO_OFFLOADING] ?: true,
                artworkColorMode = parseArtworkColorMode(preferences[ARTWORK_COLOR_MODE]),
                gridDensity = parseGridDensity(preferences[GRID_DENSITY]),
                pinyinFallbackForHan = preferences[PINYIN_FALLBACK_FOR_HAN] ?: false,
                trackSortField = trackSortField,
                trackSortDirection = parseSortDirection(
                    preferences[TRACK_SORT_DIRECTION],
                    trackSortField.defaultDirection
                ),
                albumSortField = albumSortField,
                albumSortDirection = parseSortDirection(
                    preferences[ALBUM_SORT_DIRECTION],
                    albumSortField.defaultDirection
                ),
                artistSortField = artistSortField,
                artistSortDirection = parseSortDirection(
                    preferences[ARTIST_SORT_DIRECTION],
                    artistSortField.defaultDirection
                ),
                playlistSortField = playlistSortField,
                playlistSortDirection = parseSortDirection(
                    preferences[PLAYLIST_SORT_DIRECTION],
                    playlistSortField.defaultDirection
                )
            )
        }

    override suspend fun setWhitelistPaths(paths: List<String>) {
        dataStore.edit { preferences ->
            preferences[WHITELIST_PATHS] = paths.toSet()
        }
    }

    override suspend fun setAudioOffloading(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[AUDIO_OFFLOADING] = enabled
        }
    }

    override suspend fun setArtworkColorMode(mode: ArtworkColorMode) {
        dataStore.edit { preferences ->
            preferences[ARTWORK_COLOR_MODE] = mode.name
        }
    }

    override suspend fun setGridDensity(density: GridDensity) {
        dataStore.edit { preferences ->
            preferences[GRID_DENSITY] = density.name
        }
    }

    override suspend fun setPinyinFallbackForHan(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PINYIN_FALLBACK_FOR_HAN] = enabled
        }
    }

    override suspend fun setTrackSort(field: TrackSortField, direction: SortDirection) {
        dataStore.edit { preferences ->
            preferences[TRACK_SORT_FIELD] = field.name
            preferences[TRACK_SORT_DIRECTION] = direction.name
        }
    }

    override suspend fun setAlbumSort(field: AlbumSortField, direction: SortDirection) {
        dataStore.edit { preferences ->
            preferences[ALBUM_SORT_FIELD] = field.name
            preferences[ALBUM_SORT_DIRECTION] = direction.name
        }
    }

    override suspend fun setArtistSort(field: ArtistSortField, direction: SortDirection) {
        dataStore.edit { preferences ->
            preferences[ARTIST_SORT_FIELD] = field.name
            preferences[ARTIST_SORT_DIRECTION] = direction.name
        }
    }

    override suspend fun setPlaylistSort(field: PlaylistSortField, direction: SortDirection) {
        dataStore.edit { preferences ->
            preferences[PLAYLIST_SORT_FIELD] = field.name
            preferences[PLAYLIST_SORT_DIRECTION] = direction.name
        }
    }

    private companion object {
        val WHITELIST_PATHS = stringSetPreferencesKey("whitelist_paths")
        val AUDIO_OFFLOADING = booleanPreferencesKey("audio_offloading")
        val ARTWORK_COLOR_MODE = stringPreferencesKey("artwork_color_mode")
        val GRID_DENSITY = stringPreferencesKey("grid_density")
        val PINYIN_FALLBACK_FOR_HAN = booleanPreferencesKey("pinyin_fallback_for_han")
        val TRACK_SORT_FIELD = stringPreferencesKey("track_sort_field")
        val TRACK_SORT_DIRECTION = stringPreferencesKey("track_sort_direction")
        val ALBUM_SORT_FIELD = stringPreferencesKey("album_sort_field")
        val ALBUM_SORT_DIRECTION = stringPreferencesKey("album_sort_direction")
        val ARTIST_SORT_FIELD = stringPreferencesKey("artist_sort_field")
        val ARTIST_SORT_DIRECTION = stringPreferencesKey("artist_sort_direction")
        val PLAYLIST_SORT_FIELD = stringPreferencesKey("playlist_sort_field")
        val PLAYLIST_SORT_DIRECTION = stringPreferencesKey("playlist_sort_direction")
        val DEFAULT_WHITELIST_PATHS = listOf("Music/sync/")
    }
}
