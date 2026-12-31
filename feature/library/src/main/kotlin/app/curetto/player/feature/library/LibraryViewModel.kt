package app.curetto.player.feature.library

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.map
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.GenreSummary
import app.curetto.player.core.model.JapaneseSortText
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.PagedTrackItem
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.ScanProgress
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.core.model.UserPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibraryTab(@StringRes val labelRes: Int) {
    SONGS(R.string.tab_songs),
    ALBUMS(R.string.tab_albums),
    ARTISTS(R.string.tab_artists),
    ALBUM_ARTISTS(R.string.tab_album_artists),
    FOLDERS(R.string.tab_folders),
    PLAYLISTS(R.string.tab_playlists),
    GENRES(R.string.tab_genres)
}

/** Paged songs row paired with the [queryGeneration] of the search query that produced it. */
data class SongsPagingItem(
    val item: PagedTrackItem,
    val queryGeneration: Long,
    val query: String = ""
)

/** One-shot request to scroll the songs list to a track; [token] distinguishes repeats. */
data class LocateTrackRequest(
    val fileId: Long,
    val itemIndex: Int,
    val token: Long,
    val requiredQueryGeneration: Long
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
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
                direction = current.trackSortDirection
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
            val folded = JapaneseSortText.foldForKanaSearch(search)
            albums.filter { album ->
                JapaneseSortText.containsKanaInsensitive(album.albumName, search, folded) ||
                    JapaneseSortText.containsKanaInsensitive(album.displayArtist, search, folded)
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
            val folded = JapaneseSortText.foldForKanaSearch(search)
            artists.filter { artist ->
                JapaneseSortText.containsKanaInsensitive(artist.name, search, folded) ||
                    JapaneseSortText.containsKanaInsensitive(artist.sortKey, search, folded)
            }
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
            val folded = JapaneseSortText.foldForKanaSearch(search)
            folders.filter { folder ->
                JapaneseSortText.containsKanaInsensitive(folder.folderName, search, folded) ||
                    JapaneseSortText.containsKanaInsensitive(folder.relativePath, search, folded)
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
        matchingPlaylists(playlists, search)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val currentPlayingFileId: StateFlow<Long?> = playerGateway.playbackState
        .map { state -> state.currentTrack?.fileId }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val activeSongsQuery: StateFlow<String> = trimmedQuery
        .debounce { search -> if (search.isEmpty()) 0L else SEARCH_DEBOUNCE_MS }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    private val songsQueryGenerationCounter = AtomicLong(0L)

    private val activeSongsQueryWithGeneration: StateFlow<Pair<String, Long>> = activeSongsQuery
        .drop(1)
        .map { search -> search to songsQueryGenerationCounter.incrementAndGet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "" to 0L)

    private var lastSectionQuerySort: Pair<String, SongSortPreference>? = null

    val libraryEmpty: StateFlow<Boolean?> = libraryRepository.observeVisibleTrackCount()
        .map<Int, Boolean?> { count -> count == 0 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Paged songs list with inline section headers aligned 1:1 with Room paging rows. */
    val pagedTracks: Flow<PagingData<SongsPagingItem>> = activeSongsQueryWithGeneration
        .flatMapLatest { (search, generation) ->
            libraryRepository.observePagedVisibleTracks(search).map { pagingData ->
                pagingData.map { item ->
                    SongsPagingItem(item = item, queryGeneration = generation, query = search)
                }
            }
        }
        .cachedIn(viewModelScope)

    /** Header item indices for the fast index rail, mapping each section label to its row. */
    val sectionStarts: StateFlow<Map<String, Int>> = combine(
        activeSongsQuery,
        songSortPreference,
        libraryRepository.observeVisibleTracksChanged().onStart { emit(Unit) }
    ) { search, sort, _ -> search to sort }
        .flatMapLatest { (search, sort) ->
            val key = search to sort
            val keyChanged = lastSectionQuerySort != key
            lastSectionQuerySort = key
            if (sort.field == TrackSortField.TITLE || sort.field == TrackSortField.ARTIST) {
                flow {
                    if (keyChanged) emit(emptyMap())
                    emit(libraryRepository.getVisibleSectionStarts(search))
                }.catch { emit(emptyMap()) }
            } else {
                flowOf(emptyMap())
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
            val folded = JapaneseSortText.foldForKanaSearch(search)
            artists.filter { artist ->
                JapaneseSortText.containsKanaInsensitive(artist.name, search, folded) ||
                    JapaneseSortText.containsKanaInsensitive(artist.sortKey, search, folded)
            }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val genres: StateFlow<List<GenreSummary>> = combine(
        libraryRepository.observeGenres(),
        trimmedQuery
    ) { genres, search ->
        if (search.isEmpty()) {
            genres
        } else {
            val folded = JapaneseSortText.foldForKanaSearch(search)
            genres.filter { genre ->
                JapaneseSortText.containsKanaInsensitive(genre.name, search, folded)
            }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _messages = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiText> = _messages.asSharedFlow()

    private val _locateRequest = MutableStateFlow<LocateTrackRequest?>(null)
    val locateRequest: StateFlow<LocateTrackRequest?> = _locateRequest.asStateFlow()

    private var locateToken: Long = 0L
    private var locateJob: Job? = null
    private var playbackJob: Job? = null
    private var trackSortJob: Job? = null
    private var albumSortJob: Job? = null
    private var artistSortJob: Job? = null
    private var playlistSortJob: Job? = null
    private var pendingTrackSort: SongSortPreference? = null
    private var pendingAlbumSort: Pair<AlbumSortField, SortDirection>? = null
    private var pendingArtistSort: Pair<ArtistSortField, SortDirection>? = null
    private var pendingPlaylistSort: Pair<PlaylistSortField, SortDirection>? = null

    fun onQueryChange(value: String) {
        query.value = truncateSearchQuery(value)
    }

    /** Scrolls the songs list to the playing track, clearing any search query first. */
    fun requestLocateCurrentTrack() {
        val playing = playerGateway.playbackState.value.currentTrack ?: return
        locateJob?.cancel()
        locateJob = viewModelScope.launch {
            if (query.value.isNotEmpty()) {
                query.value = ""
            }
            val located = runSuspendCatching {
                libraryRepository.locateVisibleTrack(
                    fileId = playing.fileId,
                    trackFingerprint = playing.trackFingerprint
                )
            }
            if (located.isFailure) {
                _messages.tryEmit(UiText.StringResource(R.string.message_library_action_failed))
                return@launch
            }
            val target = located.getOrNull()
            if (target == null) {
                _messages.tryEmit(UiText.StringResource(R.string.message_locate_not_visible))
                return@launch
            }
            val (_, targetGeneration) = activeSongsQueryWithGeneration
                .first { (search, _) -> search.isEmpty() }
            _locateRequest.value = LocateTrackRequest(
                fileId = target.fileId,
                itemIndex = target.itemIndex,
                token = ++locateToken,
                requiredQueryGeneration = targetGeneration
            )
        }
    }

    fun consumeLocateRequest(token: Long) {
        if (_locateRequest.value?.token == token) {
            _locateRequest.value = null
        }
    }

    /** Plays the currently displayed (query-filtered, sorted) song list at [track]. */
    fun playAt(track: TrackSummary, query: String = activeSongsQuery.value) {
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            runSuspendCatching {
                val list = libraryRepository.getPlayableVisibleTracks(query)
                val index = list.indexOfFirst { it.fileId == track.fileId }
                if (index >= 0) {
                    playerGateway.playTracks(list, index)
                } else {
                    playerGateway.playTracks(listOf(track), 0)
                }
            }.onFailure {
                _messages.tryEmit(UiText.StringResource(R.string.message_playback_failed))
            }
        }
    }

    /** Plays the whole currently displayed song list in its visible order. */
    fun playAll() {
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            runSuspendCatching {
                val list = libraryRepository.getPlayableVisibleTracks(activeSongsQuery.value)
                if (list.isEmpty()) return@runSuspendCatching
                playerGateway.playTracks(list, startIndex = 0)
            }.onFailure {
                _messages.tryEmit(UiText.StringResource(R.string.message_playback_failed))
            }
        }
    }

    /**
     * Selects [field] for songs. Re-selecting the active field flips its direction; selecting
     * another field starts from that field's semantic default direction.
     */
    fun setTrackSort(field: TrackSortField) {
        val current = pendingTrackSort ?: SongSortPreference(
            field = preferences.value.trackSortField,
            direction = preferences.value.trackSortDirection
        )
        val direction = if (current.field == field) {
            current.direction.toggled()
        } else {
            field.defaultDirection
        }
        val next = SongSortPreference(field = field, direction = direction)
        pendingTrackSort = next
        trackSortJob?.cancel()
        trackSortJob = viewModelScope.launch {
            try {
                runSuspendCatching { preferencesRepository.setTrackSort(field, direction) }
                    .onFailure {
                        _messages.tryEmit(
                            UiText.StringResource(R.string.message_library_action_failed)
                        )
                    }
            } finally {
                if (pendingTrackSort == next) {
                    pendingTrackSort = null
                }
            }
        }
    }

    fun setAlbumSort(field: AlbumSortField) {
        val current = pendingAlbumSort ?: (
            preferences.value.albumSortField to preferences.value.albumSortDirection
            )
        val direction = if (current.first == field) {
            current.second.toggled()
        } else {
            field.defaultDirection
        }
        val next = field to direction
        pendingAlbumSort = next
        albumSortJob?.cancel()
        albumSortJob = viewModelScope.launch {
            try {
                runSuspendCatching { preferencesRepository.setAlbumSort(field, direction) }
                    .onFailure {
                        _messages.tryEmit(
                            UiText.StringResource(R.string.message_library_action_failed)
                        )
                    }
            } finally {
                if (pendingAlbumSort == next) {
                    pendingAlbumSort = null
                }
            }
        }
    }

    fun setArtistSort(field: ArtistSortField) {
        val current = pendingArtistSort ?: (
            preferences.value.artistSortField to preferences.value.artistSortDirection
            )
        val direction = if (current.first == field) {
            current.second.toggled()
        } else {
            field.defaultDirection
        }
        val next = field to direction
        pendingArtistSort = next
        artistSortJob?.cancel()
        artistSortJob = viewModelScope.launch {
            try {
                runSuspendCatching { preferencesRepository.setArtistSort(field, direction) }
                    .onFailure {
                        _messages.tryEmit(
                            UiText.StringResource(R.string.message_library_action_failed)
                        )
                    }
            } finally {
                if (pendingArtistSort == next) {
                    pendingArtistSort = null
                }
            }
        }
    }

    fun setPlaylistSort(field: PlaylistSortField) {
        val current = pendingPlaylistSort ?: (
            preferences.value.playlistSortField to preferences.value.playlistSortDirection
            )
        val direction = if (current.first == field) {
            current.second.toggled()
        } else {
            field.defaultDirection
        }
        val next = field to direction
        pendingPlaylistSort = next
        playlistSortJob?.cancel()
        playlistSortJob = viewModelScope.launch {
            try {
                runSuspendCatching { preferencesRepository.setPlaylistSort(field, direction) }
                    .onFailure {
                        _messages.tryEmit(
                            UiText.StringResource(R.string.message_library_action_failed)
                        )
                    }
            } finally {
                if (pendingPlaylistSort == next) {
                    pendingPlaylistSort = null
                }
            }
        }
    }

    /** Plays a random pick (or smart pick) from the currently displayed tracks. */
    fun playRandom(smartPick: Boolean) {
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            runSuspendCatching {
                val list = libraryRepository.getPlayableVisibleTracks(activeSongsQuery.value)
                if (list.isEmpty()) return@runSuspendCatching
                playerGateway.playRandom(list, smartPick = smartPick)
            }.onFailure {
                _messages.tryEmit(UiText.StringResource(R.string.message_playback_failed))
            }
        }
    }

    suspend fun resolveTrackSummary(fileId: Long): TrackSummary? =
        libraryRepository.getTrackDetail(fileId)?.summary

    /** Loads the visible tracks carrying [genreName] on demand for the genre sheet. */
    suspend fun loadGenreTracks(genreName: String): List<TrackSummary> =
        libraryRepository.getGenreTracks(genreName)

    fun playTracks(tracks: List<TrackSummary>, startIndex: Int) {
        if (tracks.isEmpty()) return
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            runSuspendCatching {
                playerGateway.playTracks(tracks, startIndex.coerceIn(0, tracks.lastIndex))
            }.onFailure {
                _messages.tryEmit(UiText.StringResource(R.string.message_playback_failed))
            }
        }
    }

    fun enqueueNext(track: TrackSummary) {
        viewModelScope.launch {
            runSuspendCatching { playerGateway.enqueueNext(track) }
                .onFailure {
                    _messages.tryEmit(UiText.StringResource(R.string.message_playback_failed))
                }
        }
    }

    fun onGenreTracksLoadFailed() {
        _messages.tryEmit(UiText.StringResource(R.string.message_library_action_failed))
    }

    fun addToPlaylist(playlistId: Long, playlistName: String, track: TrackSummary) {
        viewModelScope.launch {
            runSuspendCatching { libraryRepository.addTracksToPlaylist(playlistId, listOf(track)) }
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
            runSuspendCatching {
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
            runSuspendCatching { libraryRepository.createPlaylist(trimmed) }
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
            runSuspendCatching { libraryRepository.triggerIncrementalScan() }
                .onFailure {
                    _messages.tryEmit(UiText.StringResource(R.string.message_scan_start_failed))
                }
        }
    }
}

internal const val MAX_SEARCH_QUERY_LENGTH = 512
private const val SEARCH_DEBOUNCE_MS = 180L

internal fun truncateSearchQuery(value: String, maxLength: Int = MAX_SEARCH_QUERY_LENGTH): String {
    if (value.length <= maxLength) return value
    var end = maxLength.coerceAtLeast(0)
    if (end > 0 && value[end - 1].isHighSurrogate()) {
        end--
    }
    return value.substring(0, end)
}

private fun SortDirection.toggled(): SortDirection =
    if (this == SortDirection.ASCENDING) SortDirection.DESCENDING else SortDirection.ASCENDING

private data class SongSortPreference(val field: TrackSortField, val direction: SortDirection)
