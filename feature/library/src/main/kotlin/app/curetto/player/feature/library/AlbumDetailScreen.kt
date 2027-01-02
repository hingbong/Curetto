package app.curetto.player.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.animation.curettoSharedElement
import app.curetto.player.core.designsystem.component.CurettoSnackbarHost
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.component.TrackArtistTargets
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.AddToPlaylistDialog
import app.curetto.player.feature.library.components.DraggableFastScrollbar
import app.curetto.player.feature.library.components.FAST_SCROLLBAR_TOUCH_GUTTER
import app.curetto.player.feature.library.components.TrackInspectorHost
import app.curetto.player.feature.library.components.TrackOverflowMenu
import app.curetto.player.feature.library.components.TrackRow
import app.curetto.player.feature.library.components.rememberTrackInspectorState
import app.curetto.player.feature.library.navigation.AlbumDetailKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel(assistedFactory = AlbumDetailViewModel.Factory::class)
class AlbumDetailViewModel @AssistedInject constructor(
    @Assisted val key: AlbumDetailKey,
    private val libraryRepository: LibraryRepository,
    private val playerGateway: PlayerGateway
) : ViewModel() {

    val tracks: StateFlow<List<TrackSummary>> = libraryRepository.observeAlbumTracks(key.albumKey)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val playlists: StateFlow<List<PlaylistSummary>> = libraryRepository.observePlaylists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _messages = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiText> = _messages.asSharedFlow()

    fun playAt(list: List<TrackSummary>, index: Int) {
        if (index !in list.indices) return
        viewModelScope.launch {
            runSuspendCatching { playerGateway.playTracks(list, index) }
                .onFailure {
                    _messages.tryEmit(UiText.StringResource(R.string.message_playback_failed))
                }
        }
    }

    fun playRandom(list: List<TrackSummary>) {
        if (list.isEmpty()) return
        viewModelScope.launch {
            runSuspendCatching { playerGateway.playRandom(list) }
                .onFailure {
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

    @AssistedFactory
    interface Factory {
        fun create(key: AlbumDetailKey): AlbumDetailViewModel
    }
}

@Composable
fun AlbumDetailScreen(
    key: AlbumDetailKey,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onOpenArtist: (artistName: String, albumArtistOnly: Boolean) -> Unit = { _, _ -> }
) {
    val viewModel: AlbumDetailViewModel =
        hiltViewModel<AlbumDetailViewModel, AlbumDetailViewModel.Factory>(
            creationCallback = { factory -> factory.create(key) }
        )
    val tracks = viewModel.tracks.collectAsStateWithLifecycle().value
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val trackInspector = rememberTrackInspectorState(onOpenArtist = onOpenArtist)
    var addToPlaylistTargetFileId by rememberSaveable { mutableStateOf<Long?>(null) }
    val addToPlaylistTarget = remember(addToPlaylistTargetFileId, tracks) {
        addToPlaylistTargetFileId?.let { id -> tracks.firstOrNull { it.fileId == id } }
    }
    val listState = rememberLazyListState()
    val canScroll by remember(listState) {
        derivedStateOf { listState.canScrollForward || listState.canScrollBackward }
    }
    val header = remember(tracks, key.albumKey) { albumDetailHeader(tracks, key.albumKey) }

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { CurettoSnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = header.albumName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_arrow_back),
                            contentDescription = stringResource(DesignR.string.action_back)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        if (tracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.album_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val layoutDirection = LocalLayoutDirection.current
            val miniPlayerPadding = LocalMiniPlayerPadding.current
            val horizontalCutout = WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(horizontalCutout),
                    contentPadding = PaddingValues(
                        start = innerPadding.calculateStartPadding(layoutDirection),
                        top = innerPadding.calculateTopPadding(),
                        end = innerPadding.calculateEndPadding(layoutDirection) +
                            if (canScroll) FAST_SCROLLBAR_TOUCH_GUTTER else 0.dp,
                        bottom = innerPadding.calculateBottomPadding() + miniPlayerPadding + 16.dp
                    )
                ) {
                    item(key = "album_header", contentType = "header") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CurettoArtwork(
                                contentUri = header.artworkUri,
                                albumKey = key.albumKey,
                                contentDescription = header.albumName,
                                modifier = Modifier
                                    .fillMaxWidth(0.62f)
                                    .aspectRatio(1f)
                                    .curettoSharedElement(key = "album_art_${key.albumKey}"),
                                shape = RoundedCornerShape(20.dp)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = header.albumName,
                                    style = MaterialTheme.typography.headlineSmall,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (header.hasHiRes) {
                                    HiResBadge()
                                }
                            }
                            if (header.artistTargets.names.isNotEmpty()) {
                                Text(
                                    text = header.artistTargets.names
                                        .joinToString(separator = " / "),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .padding(top = 4.dp)
                                        .clickable {
                                            trackInspector.openArtist(header.artistTargets)
                                        }
                                )
                            }
                            Text(
                                text = if (header.year != null) {
                                    pluralStringResource(
                                        R.plurals.album_summary_with_year,
                                        tracks.size,
                                        header.year.toString(),
                                        tracks.size
                                    )
                                } else {
                                    pluralStringResource(
                                        R.plurals.track_count,
                                        tracks.size,
                                        tracks.size
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = { viewModel.playAt(tracks, 0) }
                                ) {
                                    Icon(
                                        painter = painterResource(DesignR.drawable.ic_play_arrow),
                                        contentDescription = null
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.play_all))
                                }
                                FilledTonalButton(
                                    onClick = { viewModel.playRandom(tracks) }
                                ) {
                                    Icon(
                                        painter = painterResource(DesignR.drawable.ic_shuffle),
                                        contentDescription = null
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.play_random))
                                }
                            }
                        }
                    }
                    itemsIndexed(
                        items = tracks,
                        key = { _, track -> track.fileId },
                        contentType = { _, _ -> "track" }
                    ) { index, track ->
                        TrackRow(
                            track = track,
                            onClick = { viewModel.playAt(tracks, index) },
                            trailing = {
                                TrackOverflowMenu(
                                    track = track,
                                    onEnqueueNext = { viewModel.enqueueNext(track) },
                                    onAddToPlaylist = { addToPlaylistTargetFileId = track.fileId },
                                    onViewArtist = trackInspector::openArtist,
                                    onManageLyrics = { trackInspector.openLyricsManager(track) },
                                    onOpenTrackDetail = { trackInspector.openTrackDetail(track) }
                                )
                            }
                        )
                    }
                }
                DraggableFastScrollbar(
                    listState = listState,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .windowInsetsPadding(horizontalCutout)
                        .padding(
                            top = innerPadding.calculateTopPadding() + 8.dp,
                            bottom = innerPadding.calculateBottomPadding() +
                                miniPlayerPadding + 16.dp,
                            end = innerPadding.calculateEndPadding(layoutDirection) + 4.dp
                        ),
                    labelForIndex = { index -> tracks.getOrNull(index - 1)?.title }
                )
            }
        }
    }

    val target = addToPlaylistTarget
    if (target != null) {
        val playlists by viewModel.playlists.collectAsStateWithLifecycle()
        val fallbackPlaylistName = stringResource(R.string.playlist_default_name)
        AddToPlaylistDialog(
            playlists = playlists,
            onDismiss = { addToPlaylistTargetFileId = null },
            onSelectPlaylist = { playlistId ->
                val playlistName = playlists.firstOrNull { it.id == playlistId }?.name
                    ?: fallbackPlaylistName
                addToPlaylistTargetFileId = null
                viewModel.addToPlaylist(playlistId, playlistName, target)
            },
            onCreatePlaylist = { name ->
                addToPlaylistTargetFileId = null
                viewModel.createPlaylistAndAdd(name, target)
            }
        )
    }

    TrackInspectorHost(
        state = trackInspector,
        snackbarHostState = snackbarHostState
    )
}

internal data class AlbumDetailHeader(
    val albumName: String,
    val artistTargets: TrackArtistTargets,
    val year: Int?,
    val artworkUri: String?,
    val hasHiRes: Boolean
)

internal fun albumDetailHeader(
    tracks: List<TrackSummary>,
    fallbackName: String
): AlbumDetailHeader {
    val albumArtists = tracks.flatMap { it.albumArtists }
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinctBy { it.lowercase(Locale.ROOT) }
    val artistTargets = if (albumArtists.isNotEmpty()) {
        TrackArtistTargets(names = albumArtists, albumArtistOnly = true)
    } else {
        TrackArtistTargets(
            names = tracks.flatMap { it.artists }
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinctBy { it.lowercase(Locale.ROOT) },
            albumArtistOnly = false
        )
    }
    return AlbumDetailHeader(
        albumName = tracks.firstOrNull()?.albumName?.takeIf { it.isNotBlank() }
            ?: fallbackName,
        artistTargets = artistTargets,
        year = tracks.firstNotNullOfOrNull { it.year },
        artworkUri = tracks.firstOrNull { it.hasArtwork }?.contentUri
            ?: tracks.firstOrNull()?.contentUri,
        hasHiRes = tracks.any { it.isHiRes }
    )
}
