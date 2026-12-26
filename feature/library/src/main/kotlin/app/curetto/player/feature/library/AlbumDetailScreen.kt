package app.curetto.player.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.CurettoSnackbarHost
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.AddToPlaylistDialog
import app.curetto.player.feature.library.components.TrackOverflowMenu
import app.curetto.player.feature.library.components.TrackRow
import app.curetto.player.feature.library.navigation.AlbumDetailKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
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

    fun playAt(index: Int) {
        val list = tracks.value
        if (index !in list.indices) return
        viewModelScope.launch { playerGateway.playTracks(list, index) }
    }

    fun playAll() {
        val list = tracks.value
        if (list.isEmpty()) return
        viewModelScope.launch { playerGateway.playTracks(list, 0) }
    }

    fun playRandom() {
        val list = tracks.value
        if (list.isEmpty()) return
        viewModelScope.launch { playerGateway.playRandom(list) }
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

    @AssistedFactory
    interface Factory {
        fun create(key: AlbumDetailKey): AlbumDetailViewModel
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumDetailScreen(
    key: AlbumDetailKey,
    onBack: () -> Unit = {},
    onOpenArtist: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val viewModel: AlbumDetailViewModel =
        hiltViewModel<AlbumDetailViewModel, AlbumDetailViewModel.Factory>(
            creationCallback = { factory -> factory.create(key) }
        )
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var addToPlaylistTarget by remember { mutableStateOf<TrackSummary?>(null) }
    val listState = rememberLazyListState()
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
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(bottom = LocalMiniPlayerPadding.current + 16.dp)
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
                                .aspectRatio(1f),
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
                        if (header.artists.isNotEmpty()) {
                            Text(
                                text = header.artists.joinToString(separator = " / "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .clickable { onOpenArtist(header.artists.first()) }
                            )
                        }
                        Text(
                            text = if (header.year != null) {
                                stringResource(
                                    R.string.album_summary_with_year,
                                    header.year.toString(),
                                    tracks.size
                                )
                            } else {
                                stringResource(R.string.track_count, tracks.size)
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
                            FilledTonalButton(onClick = viewModel::playAll) {
                                Icon(
                                    painter = painterResource(DesignR.drawable.ic_play_arrow),
                                    contentDescription = null
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.play_all))
                            }
                            FilledTonalButton(onClick = viewModel::playRandom) {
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
                        onClick = { viewModel.playAt(index) },
                        trailing = {
                            TrackOverflowMenu(
                                onEnqueueNext = { viewModel.enqueueNext(track) },
                                onAddToPlaylist = { addToPlaylistTarget = track }
                            )
                        }
                    )
                }
            }
        }
    }

    val target = addToPlaylistTarget
    if (target != null) {
        val playlists by viewModel.playlists.collectAsStateWithLifecycle()
        val fallbackPlaylistName = stringResource(R.string.playlist_default_name)
        AddToPlaylistDialog(
            playlists = playlists,
            onDismiss = { addToPlaylistTarget = null },
            onSelectPlaylist = { playlistId ->
                val playlistName = playlists.firstOrNull { it.id == playlistId }?.name
                    ?: fallbackPlaylistName
                addToPlaylistTarget = null
                viewModel.addToPlaylist(playlistId, playlistName, target)
            },
            onCreatePlaylist = { name ->
                addToPlaylistTarget = null
                viewModel.createPlaylistAndAdd(name, target)
            }
        )
    }
}

private data class AlbumDetailHeader(
    val albumName: String,
    val artists: List<String>,
    val year: Int?,
    val artworkUri: String?,
    val hasHiRes: Boolean
)

private fun albumDetailHeader(tracks: List<TrackSummary>, fallbackName: String): AlbumDetailHeader {
    val albumArtists = tracks.flatMap { it.albumArtists }.distinct()
    return AlbumDetailHeader(
        albumName = tracks.firstOrNull()?.albumName?.takeIf { it.isNotBlank() } ?: fallbackName,
        artists = albumArtists.ifEmpty { tracks.flatMap { it.artists }.distinct() },
        year = tracks.firstNotNullOfOrNull { it.year },
        artworkUri = tracks.firstOrNull { it.hasArtwork }?.contentUri
            ?: tracks.firstOrNull()?.contentUri,
        hasHiRes = tracks.any { it.isHiRes }
    )
}
