package app.curetto.player.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.CreatePlaylistDialog
import app.curetto.player.feature.library.components.DraggableFastIndexBar
import app.curetto.player.feature.library.components.TrackOverflowMenu
import app.curetto.player.feature.library.components.TrackRow
import kotlin.math.abs
import kotlinx.coroutines.delay

internal fun GridDensity.gridCellMinSize(): Dp = when (this) {
    GridDensity.COMPACT -> 132.dp
    GridDensity.STANDARD -> 156.dp
    GridDensity.RELAXED -> 184.dp
}

@Composable
internal fun EmptyTabMessage(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/** Section label for a track sort key (A-Z, kana, kanji for unresolved kanji, or #). */
internal fun sectionKeyFor(sortKey: String?): String = JapaneseSorting.sectionKey(sortKey)

@Composable
internal fun SongsTab(
    tracks: List<TrackSummary>,
    query: String,
    currentPlayingFileId: Long?,
    locateRequest: LocateTrackRequest?,
    onLocateConsumed: (Long) -> Unit,
    onPlay: (Int) -> Unit,
    onPlayRandom: () -> Unit,
    onSmartPick: () -> Unit,
    onEnqueueNext: (TrackSummary) -> Unit,
    onAddToPlaylist: (TrackSummary) -> Unit
) {
    if (tracks.isEmpty()) {
        EmptyTabMessage(
            if (query.isBlank()) {
                stringResource(R.string.songs_empty)
            } else {
                stringResource(R.string.songs_no_match)
            }
        )
        return
    }
    val grouped: Map<String, List<Int>> = remember(tracks) {
        val map = LinkedHashMap<String, MutableList<Int>>()
        tracks.forEachIndexed { index, track ->
            map.getOrPut(sectionKeyFor(track.sortKey)) { mutableListOf() }.add(index)
        }
        map
    }
    val sectionStarts: Map<String, Int> = remember(grouped) {
        val starts = HashMap<String, Int>()
        var cursor = 0
        grouped.forEach { (key, indices) ->
            starts[key] = cursor
            cursor += 1 + indices.size
        }
        starts
    }
    val sections = remember(grouped) { grouped.keys.toList() }
    val itemIndicesByFileId: Map<Long, Int> = remember(tracks) {
        val indexByFileId = HashMap<Long, Int>()
        var cursor = 0
        grouped.values.forEach { indices ->
            cursor += 1
            indices.forEach { trackIndex ->
                indexByFileId[tracks[trackIndex].fileId] = cursor
                cursor += 1
            }
        }
        indexByFileId
    }
    val listState = rememberLazyListState()
    var highlightedFileId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(locateRequest, itemIndicesByFileId) {
        val request = locateRequest ?: return@LaunchedEffect
        val targetIndex = itemIndicesByFileId[request.fileId] ?: return@LaunchedEffect
        if (abs(listState.firstVisibleItemIndex - targetIndex) > 30) {
            listState.scrollToItem(targetIndex, scrollOffset = -120)
        } else {
            listState.animateScrollToItem(targetIndex, scrollOffset = -120)
        }
        highlightedFileId = request.fileId
        onLocateConsumed(request.token)
    }

    LaunchedEffect(highlightedFileId) {
        val highlighted = highlightedFileId ?: return@LaunchedEffect
        delay(1_800L)
        if (highlightedFileId == highlighted) {
            highlightedFileId = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(onClick = onPlayRandom) {
                Icon(imageVector = Icons.Filled.Shuffle, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.play_random))
            }
            FilledTonalButton(onClick = onSmartPick) {
                Icon(imageVector = Icons.Filled.AutoAwesome, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.songs_play_smart))
            }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
            ) {
                grouped.forEach { (key, indices) ->
                    item(key = "header_$key") {
                        Text(
                            text = key,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 12.dp,
                                    bottom = 4.dp
                                )
                        )
                    }
                    listItems(
                        items = indices,
                        key = { index -> tracks[index].fileId }
                    ) { index ->
                        val track = tracks[index]
                        TrackRow(
                            track = track,
                            onClick = { onPlay(index) },
                            isCurrentPlaying = track.fileId == currentPlayingFileId,
                            isHighlighted = track.fileId == highlightedFileId,
                            trailing = {
                                TrackOverflowMenu(
                                    onEnqueueNext = { onEnqueueNext(track) },
                                    onAddToPlaylist = { onAddToPlaylist(track) }
                                )
                            }
                        )
                    }
                }
                item(key = "songs_end_spacer") {
                    Spacer(modifier = Modifier.height(96.dp))
                }
            }
            DraggableFastIndexBar(
                sections = sections,
                sectionStarts = sectionStarts,
                listState = listState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(top = 8.dp, bottom = 92.dp, end = 4.dp)
            )
        }
    }
}

@Composable
internal fun AlbumsTab(
    albums: List<AlbumSummary>,
    query: String,
    gridMinSize: Dp,
    onOpenAlbum: (String) -> Unit
) {
    if (albums.isEmpty()) {
        EmptyTabMessage(
            text = if (query.isNotBlank()) {
                stringResource(R.string.library_search_no_match)
            } else {
                stringResource(R.string.albums_empty)
            }
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = gridMinSize),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        gridItems(items = albums, key = { it.albumKey }) { album ->
            AlbumCard(album = album, onClick = { onOpenAlbum(album.albumKey) })
        }
    }
}

@Composable
private fun AlbumCard(album: AlbumSummary, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column {
            CurettoArtwork(
                contentUri = album.artworkUri,
                albumKey = album.albumKey,
                contentDescription = album.albumName,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            )
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = album.albumName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (album.hasHiResTrack) {
                        HiResBadge(modifier = Modifier.padding(start = 6.dp))
                    }
                }
                val subtitle = listOfNotNull(
                    album.displayArtist.takeIf { it.isNotBlank() },
                    album.year?.toString()
                ).joinToString(separator = " · ")
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.track_count, album.trackCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun ArtistsTab(
    artists: List<ArtistSummary>,
    query: String,
    gridMinSize: Dp,
    onOpenArtist: (String) -> Unit
) {
    if (artists.isEmpty()) {
        EmptyTabMessage(
            text = if (query.isNotBlank()) {
                stringResource(R.string.library_search_no_match)
            } else {
                stringResource(R.string.artists_empty)
            }
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = gridMinSize),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        gridItems(items = artists, key = { it.name }) { artist ->
            ArtistCard(artist = artist, onClick = { onOpenArtist(artist.name) })
        }
    }
}

@Composable
private fun ArtistCard(artist: ArtistSummary, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CurettoArtwork(
                contentUri = artist.artworkUri,
                albumKey = "",
                contentDescription = artist.name,
                modifier = Modifier
                    .fillMaxWidth(0.8f)
                    .aspectRatio(1f),
                shape = CircleShape
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = artist.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = stringResource(
                    R.string.artist_summary,
                    artist.trackCount,
                    artist.albumCount
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun FoldersTab(
    folders: List<FolderSummary>,
    query: String,
    onOpenFolder: (String) -> Unit
) {
    if (folders.isEmpty()) {
        EmptyTabMessage(
            text = if (query.isNotBlank()) {
                stringResource(R.string.library_search_no_match)
            } else {
                stringResource(R.string.folders_empty)
            }
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp)
    ) {
        listItems(items = folders, key = { it.relativePath }) { folder ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenFolder(folder.relativePath) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                ) {
                    Text(
                        text = folder.folderName.ifBlank { folder.relativePath },
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = folder.relativePath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = stringResource(R.string.track_count, folder.trackCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun PlaylistsTab(
    playlists: List<PlaylistSummary>,
    query: String,
    gridMinSize: Dp,
    onOpenPlaylist: (Long) -> Unit,
    onCreatePlaylist: (String) -> Unit
) {
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.End
        ) {
            FilledTonalButton(onClick = { showCreateDialog = true }) {
                Icon(imageVector = Icons.Filled.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.playlists_create))
            }
        }
        if (playlists.isEmpty()) {
            EmptyTabMessage(
                text = if (query.isNotBlank()) {
                    stringResource(R.string.library_search_no_match)
                } else {
                    stringResource(R.string.playlists_empty)
                }
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = gridMinSize),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 96.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                gridItems(items = playlists, key = { it.id }) { playlist ->
                    PlaylistCard(playlist = playlist, onClick = { onOpenPlaylist(playlist.id) })
                }
            }
        }
    }
    if (showCreateDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name ->
                showCreateDialog = false
                onCreatePlaylist(name)
            }
        )
    }
}

@Composable
private fun PlaylistCard(playlist: PlaylistSummary, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column {
            CurettoArtwork(
                contentUri = playlist.artworkUri,
                albumKey = "",
                contentDescription = playlist.name,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            )
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = playlist.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = stringResource(R.string.track_count, playlist.trackCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GenresTab(
    genres: List<GenreSummary>,
    query: String,
    allTracks: List<TrackSummary>,
    onPlayTracks: (List<TrackSummary>, Int) -> Unit
) {
    var selectedGenre by remember { mutableStateOf<GenreSummary?>(null) }
    if (genres.isEmpty()) {
        EmptyTabMessage(
            text = if (query.isNotBlank()) {
                stringResource(R.string.library_search_no_match)
            } else {
                stringResource(R.string.genres_empty)
            }
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp)
    ) {
        listItems(items = genres, key = { it.name }) { genre ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { selectedGenre = genre }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = genre.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                )
                Text(
                    text = stringResource(R.string.track_count, genre.trackCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    val genre = selectedGenre
    if (genre != null) {
        val genreTracks = remember(allTracks, genre.name) {
            allTracks.filter { track ->
                track.genres.any { it.equals(genre.name, ignoreCase = true) }
            }
        }
        ModalBottomSheet(onDismissRequest = { selectedGenre = null }) {
            Text(
                text = stringResource(R.string.genre_sheet_title, genre.name),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            if (genreTracks.isEmpty()) {
                Text(
                    text = stringResource(R.string.genre_sheet_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                ) {
                    itemsIndexed(items = genreTracks, key = { _, track ->
                        track.fileId
                    }) { index, track ->
                        TrackRow(
                            track = track,
                            onClick = {
                                onPlayTracks(genreTracks, index)
                                selectedGenre = null
                            }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
