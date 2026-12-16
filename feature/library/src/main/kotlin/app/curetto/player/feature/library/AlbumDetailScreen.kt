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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.TrackOverflowMenu
import app.curetto.player.feature.library.components.TrackRow
import app.curetto.player.feature.library.navigation.AlbumDetailKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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
    val albumName = tracks.firstOrNull()?.albumName?.takeIf { it.isNotBlank() } ?: key.albumKey
    val albumArtists = tracks.flatMap { it.albumArtists }.distinct()
    val artists = albumArtists.ifEmpty { tracks.flatMap { it.artists }.distinct() }
    val year = tracks.firstNotNullOfOrNull { it.year }
    val artworkUri =
        tracks.firstOrNull { it.hasArtwork }?.contentUri ?: tracks.firstOrNull()?.contentUri

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(text = albumName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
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
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(bottom = 96.dp)
            ) {
                item(key = "album_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CurettoArtwork(
                            contentUri = artworkUri,
                            albumKey = key.albumKey,
                            contentDescription = albumName,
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
                                text = albumName,
                                style = MaterialTheme.typography.headlineSmall,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (tracks.any { it.isHiRes }) {
                                HiResBadge()
                            }
                        }
                        if (artists.isNotEmpty()) {
                            Text(
                                text = artists.joinToString(separator = " / "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .clickable { onOpenArtist(artists.first()) }
                            )
                        }
                        Text(
                            text = if (year != null) {
                                stringResource(
                                    R.string.album_summary_with_year,
                                    year.toString(),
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
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = null
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.play_all))
                            }
                            FilledTonalButton(onClick = viewModel::playRandom) {
                                Icon(
                                    imageVector = Icons.Filled.Shuffle,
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
                    key = { _, track -> track.fileId }
                ) { index, track ->
                    TrackRow(
                        track = track,
                        onClick = { viewModel.playAt(index) },
                        trailing = {
                            TrackOverflowMenu(onEnqueueNext = { viewModel.enqueueNext(track) })
                        }
                    )
                }
            }
        }
    }
}
