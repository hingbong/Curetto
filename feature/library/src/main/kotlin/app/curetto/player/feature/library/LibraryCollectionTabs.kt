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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.component.fixedLineHeightSlot
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.GenreSummary
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.CreatePlaylistDialog
import app.curetto.player.feature.library.components.TrackRow

@Composable
internal fun AlbumsTab(
    albums: List<AlbumSummary>,
    query: String,
    gridMinSize: Dp,
    gridDensity: GridDensity,
    sortField: AlbumSortField,
    sortDirection: SortDirection,
    onSortSelect: (AlbumSortField) -> Unit,
    onOpenAlbum: (String) -> Unit
) {
    val gridState = rememberLazyGridState()
    val gridMetrics = gridDensity.gridMetrics(LocalMiniPlayerPadding.current + 16.dp)
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            SortSelectorChip(
                field = sortField,
                direction = sortDirection,
                options = AlbumSortField.entries,
                labelFor = { field -> stringResource(albumSortLabelRes(field)) },
                onSelect = onSortSelect
            )
        }
        if (albums.isEmpty()) {
            EmptyTabMessage(
                text = if (query.isNotBlank()) {
                    stringResource(R.string.library_search_no_match)
                } else {
                    stringResource(R.string.albums_empty)
                },
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = gridMinSize),
                modifier = Modifier.weight(1f),
                contentPadding = gridMetrics.contentPadding,
                horizontalArrangement = Arrangement.spacedBy(gridMetrics.spacing),
                verticalArrangement = Arrangement.spacedBy(gridMetrics.spacing)
            ) {
                gridItems(items = albums, key = { it.albumKey }) { album ->
                    AlbumCard(
                        album = album,
                        contentPadding = gridMetrics.cardPadding,
                        onClick = { onOpenAlbum(album.albumKey) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumCard(album: AlbumSummary, contentPadding: PaddingValues, onClick: () -> Unit) {
    val titleStyle = MaterialTheme.typography.titleSmall
    val subtitleStyle = MaterialTheme.typography.bodySmall
    val labelSmallStyle = MaterialTheme.typography.labelSmall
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
            Column(modifier = Modifier.padding(contentPadding)) {
                Row(
                    modifier = Modifier.fixedLineHeightSlot(titleStyle),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = album.albumName,
                        style = titleStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .fixedLineHeightSlot(titleStyle)
                    )
                    if (album.hasHiResTrack) {
                        HiResBadge(modifier = Modifier.padding(start = 6.dp))
                    }
                }
                val subtitle = listOfNotNull(
                    album.displayArtist.takeIf { it.isNotBlank() },
                    album.year?.toString()
                ).joinToString(separator = " · ")
                // Always reserve the subtitle slot so card heights stay aligned even without one.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .fixedLineHeightSlot(subtitleStyle)
                ) {
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = subtitleStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.track_count, album.trackCount),
                    style = labelSmallStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fixedLineHeightSlot(labelSmallStyle)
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
    gridDensity: GridDensity,
    sortField: ArtistSortField,
    sortDirection: SortDirection,
    onSortSelect: (ArtistSortField) -> Unit,
    onOpenArtist: (String) -> Unit
) {
    val gridState = rememberLazyGridState()
    val gridMetrics = gridDensity.gridMetrics(LocalMiniPlayerPadding.current + 16.dp)
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            SortSelectorChip(
                field = sortField,
                direction = sortDirection,
                options = ArtistSortField.entries,
                labelFor = { field -> stringResource(artistSortLabelRes(field)) },
                onSelect = onSortSelect
            )
        }
        if (artists.isEmpty()) {
            EmptyTabMessage(
                text = if (query.isNotBlank()) {
                    stringResource(R.string.library_search_no_match)
                } else {
                    stringResource(R.string.artists_empty)
                },
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = gridMinSize),
                modifier = Modifier.weight(1f),
                contentPadding = gridMetrics.contentPadding,
                horizontalArrangement = Arrangement.spacedBy(gridMetrics.spacing),
                verticalArrangement = Arrangement.spacedBy(gridMetrics.spacing)
            ) {
                gridItems(items = artists, key = { it.name }) { artist ->
                    ArtistCard(
                        artist = artist,
                        contentPadding = gridMetrics.artistCardPadding,
                        onClick = { onOpenArtist(artist.name) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistCard(artist: ArtistSummary, contentPadding: PaddingValues, onClick: () -> Unit) {
    val titleStyle = MaterialTheme.typography.titleSmall
    val summaryStyle = MaterialTheme.typography.labelSmall
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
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
                style = titleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .fixedLineHeightSlot(titleStyle)
            )
            Text(
                text = stringResource(
                    R.string.artist_summary,
                    artist.trackCount,
                    artist.albumCount
                ),
                style = summaryStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fixedLineHeightSlot(summaryStyle)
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
    val listState = rememberLazyListState()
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
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalMiniPlayerPadding.current + 16.dp)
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
                    painter = painterResource(DesignR.drawable.ic_folder),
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
    gridDensity: GridDensity,
    sortField: PlaylistSortField,
    sortDirection: SortDirection,
    onSortSelect: (PlaylistSortField) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onCreatePlaylist: (String) -> Unit
) {
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    val gridMetrics = gridDensity.gridMetrics(LocalMiniPlayerPadding.current + 16.dp)
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SortSelectorChip(
                field = sortField,
                direction = sortDirection,
                options = PlaylistSortField.entries,
                labelFor = { field -> stringResource(playlistSortLabelRes(field)) },
                onSelect = onSortSelect
            )
            FilledTonalButton(
                onClick = { showCreateDialog = true },
                modifier = Modifier.testTag("playlists_create_button")
            ) {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_add),
                    contentDescription = null
                )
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
                },
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = gridMinSize),
                modifier = Modifier.weight(1f),
                contentPadding = gridMetrics.contentPadding,
                horizontalArrangement = Arrangement.spacedBy(gridMetrics.spacing),
                verticalArrangement = Arrangement.spacedBy(gridMetrics.spacing)
            ) {
                gridItems(items = playlists, key = { it.id }) { playlist ->
                    PlaylistCard(
                        playlist = playlist,
                        contentPadding = gridMetrics.cardPadding,
                        onClick = { onOpenPlaylist(playlist.id) }
                    )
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
private fun PlaylistCard(
    playlist: PlaylistSummary,
    contentPadding: PaddingValues,
    onClick: () -> Unit
) {
    val titleStyle = MaterialTheme.typography.titleSmall
    val labelSmallStyle = MaterialTheme.typography.labelSmall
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
            Column(modifier = Modifier.padding(contentPadding)) {
                Row(
                    modifier = Modifier.fixedLineHeightSlot(titleStyle),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_queue_music),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = playlist.name,
                        style = titleStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .fixedLineHeightSlot(titleStyle)
                    )
                }
                Text(
                    text = stringResource(R.string.track_count, playlist.trackCount),
                    style = labelSmallStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fixedLineHeightSlot(labelSmallStyle)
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
    onLoadGenreTracks: suspend (String) -> List<TrackSummary>,
    onPlayTracks: (List<TrackSummary>, Int) -> Unit
) {
    var selectedGenre by remember { mutableStateOf<GenreSummary?>(null) }
    val listState = rememberLazyListState()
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
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalMiniPlayerPadding.current + 16.dp)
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
                    painter = painterResource(DesignR.drawable.ic_music_note),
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
        var genreTracks by remember(genre.name) {
            mutableStateOf<List<TrackSummary>?>(null)
        }
        LaunchedEffect(genre.name) {
            genreTracks = onLoadGenreTracks(genre.name)
        }
        ModalBottomSheet(onDismissRequest = { selectedGenre = null }) {
            Text(
                text = stringResource(R.string.genre_sheet_title, genre.name),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            val loadedTracks = genreTracks
            when {
                loadedTracks == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                loadedTracks.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.genre_sheet_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                    ) {
                        itemsIndexed(items = loadedTracks, key = { _, track ->
                            track.fileId
                        }) { index, track ->
                            TrackRow(
                                track = track,
                                onClick = {
                                    onPlayTracks(loadedTracks, index)
                                    selectedGenre = null
                                }
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
