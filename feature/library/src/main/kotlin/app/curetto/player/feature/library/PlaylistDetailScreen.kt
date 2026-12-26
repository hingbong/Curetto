package app.curetto.player.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.PlaylistEntry
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.feature.library.navigation.PlaylistDetailKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel(assistedFactory = PlaylistDetailViewModel.Factory::class)
class PlaylistDetailViewModel @AssistedInject constructor(
    @Assisted val key: PlaylistDetailKey,
    private val libraryRepository: LibraryRepository,
    private val playerGateway: PlayerGateway
) : ViewModel() {

    val playlist: StateFlow<PlaylistSummary?> = libraryRepository.observePlaylists()
        .map { playlists -> playlists.firstOrNull { it.id == key.playlistId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val entries: StateFlow<List<PlaylistEntry>> = libraryRepository.observePlaylistEntries(
        key.playlistId
    )
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _messages = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiText> = _messages.asSharedFlow()

    private val _deleted = MutableStateFlow(false)
    val deleted: StateFlow<Boolean> = _deleted.asStateFlow()

    /** Plays the resolved tracks of the playlist starting at the clicked entry. */
    fun playEntry(entry: PlaylistEntry) {
        if (entry.resolvedTrack == null) return
        val current = entries.value
        val resolved = current.mapNotNull { it.resolvedTrack }
        if (resolved.isEmpty()) return
        val entryIndex = current.indexOfFirst { it.position == entry.position }
        if (entryIndex < 0) return
        val startIndex = current.take(entryIndex).count { it.resolvedTrack != null }
            .coerceIn(0, resolved.lastIndex)
        viewModelScope.launch { playerGateway.playTracks(resolved, startIndex) }
    }

    fun moveEntry(entry: PlaylistEntry, up: Boolean) {
        val current = entries.value
        val entryIndex = current.indexOfFirst { it.position == entry.position }
        if (entryIndex < 0) return
        val target = current.getOrNull(if (up) entryIndex - 1 else entryIndex + 1) ?: return
        viewModelScope.launch {
            runCatching {
                libraryRepository.reorderPlaylist(key.playlistId, entry.position, target.position)
            }.onFailure {
                _messages.tryEmit(UiText.StringResource(R.string.message_reorder_failed))
            }
        }
    }

    fun removeEntry(entry: PlaylistEntry) {
        viewModelScope.launch {
            runCatching {
                libraryRepository.removeTrackFromPlaylist(key.playlistId, entry.position)
            }.onFailure {
                _messages.tryEmit(UiText.StringResource(R.string.message_remove_failed))
            }
        }
    }

    fun rename(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            runCatching { libraryRepository.renamePlaylist(key.playlistId, trimmed) }
                .onSuccess { _messages.tryEmit(UiText.StringResource(R.string.message_renamed)) }
                .onFailure {
                    _messages.tryEmit(UiText.StringResource(R.string.message_rename_failed))
                }
        }
    }

    fun delete() {
        viewModelScope.launch {
            runCatching { libraryRepository.deletePlaylist(key.playlistId) }
                .onSuccess { _deleted.value = true }
                .onFailure {
                    _messages.tryEmit(UiText.StringResource(R.string.message_delete_failed))
                }
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(key: PlaylistDetailKey): PlaylistDetailViewModel
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    key: PlaylistDetailKey,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val viewModel: PlaylistDetailViewModel =
        hiltViewModel<PlaylistDetailViewModel, PlaylistDetailViewModel.Factory>(
            creationCallback = { factory -> factory.create(key) }
        )
    val playlist by viewModel.playlist.collectAsStateWithLifecycle()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val deleted by viewModel.deleted.collectAsStateWithLifecycle()
    val title = playlist?.name ?: stringResource(R.string.playlist_default_name)
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var menuExpanded by remember { mutableStateOf(false) }
    var showRenameDialog by rememberSaveable { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val header = remember(entries) { playlistDetailHeader(entries) }

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }
    LaunchedEffect(deleted) {
        if (deleted) onBack()
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_arrow_back),
                            contentDescription = stringResource(DesignR.string.action_back)
                        )
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                painter = painterResource(DesignR.drawable.ic_more_vert),
                                contentDescription = stringResource(R.string.playlist_actions)
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.playlist_rename)) },
                                onClick = {
                                    menuExpanded = false
                                    showRenameDialog = true
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(DesignR.drawable.ic_edit),
                                        contentDescription = null
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.playlist_delete)) },
                                onClick = {
                                    menuExpanded = false
                                    showDeleteDialog = true
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(DesignR.drawable.ic_delete),
                                        contentDescription = null
                                    )
                                }
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { CurettoSnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.playlist_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(
                    top = 8.dp,
                    bottom = LocalMiniPlayerPadding.current + 16.dp
                )
            ) {
                item(key = "playlist_summary", contentType = "header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_queue_music),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                R.string.playlist_summary,
                                header.entryCount,
                                header.resolvedCount,
                                formatDurationMs(header.totalDurationMs)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                itemsIndexed(
                    items = entries,
                    key = { _, entry -> entry.position },
                    contentType = { _, _ -> "track" }
                ) { index, entry ->
                    PlaylistEntryRow(
                        entry = entry,
                        canMoveUp = index > 0,
                        canMoveDown = index < entries.lastIndex,
                        onPlay = { viewModel.playEntry(entry) },
                        onMoveUp = { viewModel.moveEntry(entry, up = true) },
                        onMoveDown = { viewModel.moveEntry(entry, up = false) },
                        onRemove = { viewModel.removeEntry(entry) }
                    )
                }
            }
        }
    }

    if (showRenameDialog) {
        RenamePlaylistDialog(
            currentName = playlist?.name.orEmpty(),
            onDismiss = { showRenameDialog = false },
            onConfirm = { name ->
                showRenameDialog = false
                viewModel.rename(name)
            }
        )
    }
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.playlist_delete)) },
            text = { Text(stringResource(R.string.playlist_delete_confirm, title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.delete()
                    }
                ) {
                    Text(stringResource(DesignR.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(DesignR.string.action_cancel))
                }
            }
        )
    }
}

private data class PlaylistDetailHeader(
    val entryCount: Int,
    val resolvedCount: Int,
    val totalDurationMs: Long
)

private fun playlistDetailHeader(entries: List<PlaylistEntry>): PlaylistDetailHeader =
    PlaylistDetailHeader(
        entryCount = entries.size,
        resolvedCount = entries.count { it.resolvedTrack != null },
        totalDurationMs = entries.sumOf { it.resolvedTrack?.durationMs ?: 0L }
    )

@Composable
private fun PlaylistEntryRow(
    entry: PlaylistEntry,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onPlay: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    val track = entry.resolvedTrack
    val playable = track != null
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = playable, onClick = onPlay)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (track != null) {
            CurettoArtwork(
                contentUri = track.contentUri,
                albumKey = track.albumKey,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                shape = RoundedCornerShape(12.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_music_note),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = track?.title ?: entry.titleSnapshot,
                style = MaterialTheme.typography.bodyLarge,
                color = if (playable) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track?.let { formatArtistsLocalized(it) } ?: entry.artistSnapshot,
                style = MaterialTheme.typography.bodySmall,
                color = if (playable) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!playable) {
                Text(
                    text = stringResource(R.string.playlist_missing_file),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                )
            }
        }
        if (track != null) {
            Text(
                text = formatDurationMs(track.durationMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_more_vert),
                    contentDescription = stringResource(R.string.playlist_entry_actions)
                )
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.playlist_move_up)) },
                    onClick = {
                        menuExpanded = false
                        onMoveUp()
                    },
                    enabled = canMoveUp,
                    leadingIcon = {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_keyboard_arrow_up),
                            contentDescription = null
                        )
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.playlist_move_down)) },
                    onClick = {
                        menuExpanded = false
                        onMoveDown()
                    },
                    enabled = canMoveDown,
                    leadingIcon = {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_keyboard_arrow_down),
                            contentDescription = null
                        )
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.playlist_remove_track)) },
                    onClick = {
                        menuExpanded = false
                        onRemove()
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_delete),
                            contentDescription = null
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun RenamePlaylistDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.playlist_rename_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.playlist_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onConfirm(name.trim()) },
                enabled = name.isNotBlank()
            ) {
                Text(stringResource(DesignR.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(DesignR.string.action_cancel))
            }
        }
    )
}
