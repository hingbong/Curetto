package app.curetto.player.feature.library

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
import androidx.compose.foundation.shape.CircleShape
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
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.TrackOverflowMenu
import app.curetto.player.feature.library.components.TrackRow
import app.curetto.player.feature.library.navigation.ArtistDetailKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Combines the repository's artist tracks with tracks where the name only appears in
 * `albumArtists`, so opening an entry from the Album Artists chip shows the right songs.
 */
@HiltViewModel(assistedFactory = ArtistDetailViewModel.Factory::class)
class ArtistDetailViewModel @AssistedInject constructor(
    @Assisted val key: ArtistDetailKey,
    libraryRepository: LibraryRepository,
    private val playerGateway: PlayerGateway
) : ViewModel() {

    val tracks: StateFlow<List<TrackSummary>> = combine(
        libraryRepository.observeArtistTracks(key.artistName),
        libraryRepository.observeVisibleTracks("")
    ) { byArtist, allTracks ->
        val merged = LinkedHashMap<Long, TrackSummary>()
        byArtist.forEach { merged[it.fileId] = it }
        allTracks.forEach { track ->
            if (track.albumArtists.any { it.equals(key.artistName, ignoreCase = true) }) {
                merged[track.fileId] = track
            }
        }
        merged.values.sortedWith(
            compareBy<TrackSummary> { it.albumName.lowercase(Locale.ROOT) }
                .thenBy { it.discNumber ?: 0 }
                .thenBy { it.trackNumber ?: 0 }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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
        fun create(key: ArtistDetailKey): ArtistDetailViewModel
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistDetailScreen(
    key: ArtistDetailKey,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val viewModel: ArtistDetailViewModel =
        hiltViewModel<ArtistDetailViewModel, ArtistDetailViewModel.Factory>(
            creationCallback = { factory -> factory.create(key) }
        )
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val artworkUri =
        tracks.firstOrNull { it.hasArtwork }?.contentUri ?: tracks.firstOrNull()?.contentUri
    val albumCount = tracks.map { it.albumKey }.distinct().size

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(text = key.artistName, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    text = stringResource(R.string.artist_empty),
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
                item(key = "artist_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CurettoArtwork(
                            contentUri = artworkUri,
                            albumKey = "",
                            contentDescription = key.artistName,
                            modifier = Modifier
                                .fillMaxWidth(0.46f)
                                .aspectRatio(1f),
                            shape = CircleShape
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = key.artistName,
                            style = MaterialTheme.typography.headlineSmall,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = stringResource(
                                R.string.artist_summary,
                                tracks.size,
                                albumCount
                            ),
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
