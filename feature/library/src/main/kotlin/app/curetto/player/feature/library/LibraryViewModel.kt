package app.curetto.player.feature.library

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.insertSeparators
import androidx.paging.map
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.ScanProgress
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.core.model.UserPreferences
import app.curetto.player.core.model.songsSectionKeyFor
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LibraryTab(@StringRes val labelRes: Int) {
    SONGS(R.string.tab_songs),
    ALBUMS(R.string.tab_albums),
    ARTISTS(R.string.tab_artists),
    ALBUM_ARTISTS(R.string.tab_album_artists),
    FOLDERS(R.string.tab_folders),
    PLAYLISTS(R.string.tab_playlists),
    GENRES(R.string.tab_genres)
}

/** A genre name with the number of visible tracks carrying it (no genre repository exists). */
data class GenreSummary(val name: String, val trackCount: Int)

/** One-shot request to scroll the songs list to a track; [token] distinguishes repeats. */
data class LocateTrackRequest(val fileId: Long, val itemIndex: Int, val token: Long)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val preferencesRepository: PreferencesRepository,
    private val playerGateway: PlayerGateway
) : ViewModel() {

    private val query = MutableStateFlow("")
    val searchQuery: StateFlow<String> = query.asStateFlow()

    private val trimmedQuery: StateFlow<String> = query
        .map { it.trim() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val preferences: StateFlow<UserPreferences> = preferencesRepository.observePreferences()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    private val songSortPreference: Flow<SongSortPreference> = preferences
        .map { current ->
            SongSortPreference(
                field = current.trackSortField,
                direction = current.trackSortDirection,
                pinyinFallbackForHan = current.pinyinFallbackForHan
            )
        }
        .distinctUntilChanged()

    val scanProgress: StateFlow<ScanProgress> = libraryRepository.observeScanProgress()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ScanProgress())

    val albums: StateFlow<List<AlbumSummary>> = combine(
        libraryRepository.observeAlbums(),
        trimmedQuery
    ) { albums, search ->
        if (search.isEmpty()) {
            albums
        } else {
            albums.filter { album ->
                album.albumName.contains(search, ignoreCase = true) ||
                    album.displayArtist.contains(search, ignoreCase = true)
            }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val artists: StateFlow<List<ArtistSummary>> = combine(
        libraryRepository.observeArtists(),
        trimmedQuery
    ) { artists, search ->
        if (search.isEmpty()) {
            artists
        } else {
            artists.filter { artist -> artist.name.contains(search, ignoreCase = true) }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val folders: StateFlow<List<FolderSummary>> = combine(
        libraryRepository.observeFolders(),
        trimmedQuery
    ) { folders, search ->
        if (search.isEmpty()) {
            folders
        } else {
            folders.filter { folder ->
                folder.folderName.contains(search, ignoreCase = true) ||
                    folder.relativePath.contains(search, ignoreCase = true)
            }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Unfiltered playlists used by the add-to-playlist dialog even while a query is active. */
    val allPlaylists: StateFlow<List<PlaylistSummary>> = libraryRepository.observePlaylists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val playlists: StateFlow<List<PlaylistSummary>> = combine(
        allPlaylists,
        trimmedQuery
    ) { playlists, search ->
        if (search.isEmpty()) {
            playlists
        } else {
            playlists.filter { playlist -> playlist.name.contains(search, ignoreCase = true) }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val currentPlayingFileId: StateFlow<Long?> = playerGateway.playbackState
        .map { state -> state.currentTrack?.fileId }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val libraryEmpty: StateFlow<Boolean> = libraryRepository.observeVisibleTrackCount()
        .map { count -> count == 0 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** Paged songs list with section headers inserted for title, artist and album sorting. */
    val pagedTracks: Flow<PagingData<SongListItem>> = combine(
        trimmedQuery,
        songSortPreference
    ) { search, sort -> search to sort }
        .flatMapLatest { (search, sort) ->
            libraryRepository.observePagedVisibleTracks(search)
                .map { pagingData -> pagingData.toSongItems(sort.field) }
        }
        .cachedIn(viewModelScope)

    /** Header item indices for the fast index rail, mapping each section label to its row. */
    val sectionStarts: StateFlow<Map<String, Int>> = combine(
        trimmedQuery,
        songSortPreference
    ) { search, sort -> search to sort }
        .flatMapLatest { (search, sort) ->
            if (sort.field == TrackSortField.TITLE || sort.field == TrackSortField.ARTIST) {
                flow { emit(libraryRepository.getVisibleSectionStarts(search)) }
            } else {
                flowOf(emptyMap<String, Int>())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val albumArtists: StateFlow<List<ArtistSummary>> = combine(
        libraryRepository.observeAlbumArtists(),
        trimmedQuery
    ) { artists, search ->
        if (search.isEmpty()) {
            artists
        } else {
            artists.filter { artist -> artist.name.contains(search, ignoreCase = true) }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val genres: StateFlow<List<GenreSummary>> = combine(
        libraryRepository.observeVisibleTracks("").map(::deriveGenres)
            .flowOn(Dispatchers.Default),
        trimmedQuery
    ) { genres, search ->
        if (search.isEmpty()) {
            genres
        } else {
            genres.filter { genre -> genre.name.contains(search, ignoreCase = true) }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _messages = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiText> = _messages.asSharedFlow()

    private val _locateRequest = MutableStateFlow<LocateTrackRequest?>(null)
    val locateRequest: StateFlow<LocateTrackRequest?> = _locateRequest.asStateFlow()

    private var locateToken: Long = 0L

    fun onQueryChange(value: String) {
        query.value = value
    }

    /** Scrolls the songs list to the playing track, clearing any search query first. */
    fun requestLocateCurrentTrack() {
        val playing = playerGateway.playbackState.value.currentTrack ?: return
        viewModelScope.launch {
            val visibleTracks = libraryRepository.getPlayableVisibleTracks("")
            val match = visibleTracks.firstOrNull { it.fileId == playing.fileId }
                ?: visibleTracks.firstOrNull { track ->
                    playing.trackFingerprint.isNotBlank() &&
                        track.trackFingerprint == playing.trackFingerprint
                }
            if (match == null) {
                _messages.tryEmit(UiText.StringResource(R.string.message_locate_not_visible))
                return@launch
            }
            val trackIndex = visibleTracks.indexOfFirst { it.fileId == match.fileId }
            if (trackIndex < 0) {
                _messages.tryEmit(UiText.StringResource(R.string.message_locate_not_visible))
                return@launch
            }
            if (query.value.isNotBlank()) {
                query.value = ""
            }
            _locateRequest.value = LocateTrackRequest(
                fileId = match.fileId,
                itemIndex = songItemIndexForTrack(
                    tracks = visibleTracks,
                    trackIndex = trackIndex,
                    sortField = preferences.value.trackSortField
                ),
                token = ++locateToken
            )
        }
    }

    fun consumeLocateRequest(token: Long) {
        if (_locateRequest.value?.token == token) {
            _locateRequest.value = null
        }
    }

    /** Plays the currently displayed (query-filtered, sorted) song list at [track]. */
    fun playAt(track: TrackSummary) {
        viewModelScope.launch {
            val list = libraryRepository.getPlayableVisibleTracks(trimmedQuery.value)
            val index = list.indexOfFirst { it.fileId == track.fileId }
            if (index < 0) return@launch
            playerGateway.playTracks(list, index)
        }
    }

    /** Plays tracks[index] of the currently displayed song list (kept for positional callers). */
    fun playAt(index: Int) {
        viewModelScope.launch {
            val list = libraryRepository.getPlayableVisibleTracks(trimmedQuery.value)
            if (index !in list.indices) return@launch
            playerGateway.playTracks(list, index)
        }
    }

    /** Plays the whole currently displayed song list in its visible order. */
    fun playAll() {
        viewModelScope.launch {
            val list = libraryRepository.getPlayableVisibleTracks(trimmedQuery.value)
            if (list.isEmpty()) return@launch
            playerGateway.playTracks(list, startIndex = 0)
        }
    }

    /**
     * Selects [field] for songs. Re-selecting the active field flips its direction; selecting
     * another field starts from that field's semantic default direction.
     */
    fun setTrackSort(field: TrackSortField) {
        val current = preferences.value
        val direction = if (current.trackSortField == field) {
            current.trackSortDirection.toggled()
        } else {
            field.defaultDirection
        }
        viewModelScope.launch { preferencesRepository.setTrackSort(field, direction) }
    }

    fun setAlbumSort(field: AlbumSortField) {
        val current = preferences.value
        val direction = if (current.albumSortField == field) {
            current.albumSortDirection.toggled()
        } else {
            field.defaultDirection
        }
        viewModelScope.launch { preferencesRepository.setAlbumSort(field, direction) }
    }

    fun setArtistSort(field: ArtistSortField) {
        val current = preferences.value
        val direction = if (current.artistSortField == field) {
            current.artistSortDirection.toggled()
        } else {
            field.defaultDirection
        }
        viewModelScope.launch { preferencesRepository.setArtistSort(field, direction) }
    }

    fun setPlaylistSort(field: PlaylistSortField) {
        val current = preferences.value
        val direction = if (current.playlistSortField == field) {
            current.playlistSortDirection.toggled()
        } else {
            field.defaultDirection
        }
        viewModelScope.launch { preferencesRepository.setPlaylistSort(field, direction) }
    }

    /** Plays a random pick (or smart pick) from the currently displayed tracks. */
    fun playRandom(smartPick: Boolean) {
        viewModelScope.launch {
            val list = libraryRepository.getPlayableVisibleTracks(trimmedQuery.value)
            if (list.isEmpty()) return@launch
            playerGateway.playRandom(list, smartPick = smartPick)
        }
    }

    /** Loads the visible tracks carrying [genreName] on demand for the genre sheet. */
    suspend fun loadGenreTracks(genreName: String): List<TrackSummary> =
        withContext(Dispatchers.Default) {
            libraryRepository.getPlayableVisibleTracks("").filter { track ->
                track.genres.any { genre -> genre.equals(genreName, ignoreCase = true) }
            }
        }

    fun playTracks(tracks: List<TrackSummary>, startIndex: Int) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            playerGateway.playTracks(tracks, startIndex.coerceIn(0, tracks.lastIndex))
        }
    }

    fun enqueueNext(track: TrackSummary) {
        viewModelScope.launch { playerGateway.enqueueNext(track) }
    }

    fun addToPlaylist(playlistId: Long, playlistName: String, track: TrackSummary) {
        viewModelScope.launch {
            runCatching { libraryRepository.addTracksToPlaylist(playlistId, listOf(track)) }
                .onSuccess {
                    _messages.tryEmit(
                        UiText.StringResource(R.string.message_added_to_playlist, playlistName)
                    )
                }
                .onFailure {
                    _messages.tryEmit(
                        UiText.StringResource(R.string.message_add_to_playlist_failed)
                    )
                }
        }
    }

    fun createPlaylistAndAdd(name: String, track: TrackSummary) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val playlistId = libraryRepository.createPlaylist(trimmed)
                libraryRepository.addTracksToPlaylist(playlistId, listOf(track))
            }.onSuccess {
                _messages.tryEmit(
                    UiText.StringResource(R.string.message_created_and_added, trimmed)
                )
            }.onFailure {
                _messages.tryEmit(UiText.StringResource(R.string.message_create_playlist_failed))
            }
        }
    }

    fun createPlaylist(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            runCatching { libraryRepository.createPlaylist(trimmed) }
                .onSuccess {
                    _messages.tryEmit(
                        UiText.StringResource(R.string.message_created_playlist, trimmed)
                    )
                }
                .onFailure {
                    _messages.tryEmit(
                        UiText.StringResource(R.string.message_create_playlist_failed)
                    )
                }
        }
    }

    fun onPermissionGranted() {
        triggerScan()
    }

    fun triggerScan() {
        viewModelScope.launch {
            runCatching { libraryRepository.triggerIncrementalScan() }
                .onFailure {
                    _messages.tryEmit(UiText.StringResource(R.string.message_scan_start_failed))
                }
        }
    }
}

private fun SortDirection.toggled(): SortDirection =
    if (this == SortDirection.ASCENDING) SortDirection.DESCENDING else SortDirection.ASCENDING

private data class SongSortPreference(
    val field: TrackSortField,
    val direction: SortDirection,
    val pinyinFallbackForHan: Boolean
)

private fun PagingData<TrackSummary>.toSongItems(
    sortField: TrackSortField
): PagingData<SongListItem> {
    val linear = sortField == TrackSortField.DATE_ADDED ||
        sortField == TrackSortField.DURATION
    val trackItems = map<TrackSummary, SongListItem.Track> { summary ->
        SongListItem.Track(summary)
    }
    return trackItems.insertSeparators<SongListItem.Track, SongListItem> { before, after ->
        if (linear || after == null) return@insertSeparators null
        val afterKey = after.summary.songSectionKey(sortField)
        val beforeKey = before?.summary?.songSectionKey(sortField)
        if (beforeKey == afterKey) {
            null
        } else {
            SongListItem.Header(sectionKey = afterKey, anchorFileId = after.summary.fileId)
        }
    }
}

private fun TrackSummary.songSectionKey(sortField: TrackSortField): String = songsSectionKeyFor(
    sortField = sortField,
    sortKey = sortKey,
    artistSortKey = artistSortKey,
    artists = artists,
    albumName = albumName
)

/** Genres derived from the visible tracks, sorted by name. */
internal fun deriveGenres(tracks: List<TrackSummary>): List<GenreSummary> = tracks
    .flatMap { track ->
        track.genres.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { name -> name to track }
            .toList()
    }
    .groupBy({ it.first }, { it.second })
    .map { (name, genreTracks) -> GenreSummary(name = name, trackCount = genreTracks.size) }
    .sortedBy { it.name.lowercase(Locale.ROOT) }
