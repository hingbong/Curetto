package app.curetto.player.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.CurettoSnackbarHost
import app.curetto.player.core.designsystem.component.TrackArtistTargets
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
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.DraggableFastScrollbar
import app.curetto.player.feature.library.components.FAST_SCROLLBAR_TOUCH_GUTTER
import app.curetto.player.feature.library.components.TrackInspectionMenuItems
import app.curetto.player.feature.library.components.TrackInspectorHost
import app.curetto.player.feature.library.components.rememberTrackInspectorState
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

    private val mutationMutex = Mutex()
    private val _mutating = MutableStateFlow(false)
    val mutating: StateFlow<Boolean> = _mutating.asStateFlow()

    fun playEntry(current: List<PlaylistEntry>, index: Int) {
        if (index !in current.indices) return
        if (current[index].resolvedTrack == null) return
        val startIndex = current.subList(0, index).count { it.resolvedTrack != null }
        val resolved = current.mapNotNull { it.resolvedTrack }
        viewModelScope.launch {
            runSuspendCatching { playerGateway.playTracks(resolved, startIndex) }
                .onFailure {
                    _messages.tryEmit(UiText.StringResource(R.string.message_playback_failed))
                }
        }
    }

    fun moveEntry(current: List<PlaylistEntry>, index: Int, up: Boolean) {
        if (_mutating.value) return
        if (index !in current.indices) return
        val entry = current[index]
        val target = current.getOrNull(if (up) index - 1 else index + 1) ?: return
        _mutating.value = true
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    runSuspendCatching {
                        libraryRepository.reorderPlaylist(
                            playlistId = key.playlistId,
                            fromPos = entry.position,
                            toPos = target.position,
                            expectedEntries = current
                        )
                    }.onFailure {
                        _messages.tryEmit(UiText.StringResource(R.string.message_reorder_failed))
                    }
                }
            } finally {
                _mutating.value = false
            }
        }
    }

    fun removeEntry(entry: PlaylistEntry, current: List<PlaylistEntry>) {
        if (_mutating.value) return
        _mutating.value = true
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    runSuspendCatching {
                        libraryRepository.removeTrackFromPlaylist(
                            playlistId = key.playlistId,
                            position = entry.position,
                            expectedEntries = current
                        )
                    }.onFailure {
                        _messages.tryEmit(UiText.StringResource(R.string.message_remove_failed))
                    }
                }
            } finally {
                _mutating.value = false
            }
        }
    }

    fun rename(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            runSuspendCatching { libraryRepository.renamePlaylist(key.playlistId, trimmed) }
                .onSuccess { _messages.tryEmit(UiText.StringResource(R.string.message_renamed)) }
                .onFailure {
                    _messages.tryEmit(UiText.StringResource(R.string.message_rename_failed))
                }
        }
    }

    fun delete() {
        viewModelScope.launch {
            runSuspendCatching { libraryRepository.deletePlaylist(key.playlistId) }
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

@Composable
fun PlaylistDetailScreen(
    key: PlaylistDetailKey,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onOpenAlbum: (String) -> Unit = {},
    onOpenArtist: (artistName: String, albumArtistOnly: Boolean) -> Unit = { _, _ -> }
) {
    val viewModel: PlaylistDetailViewModel =
        hiltViewModel<PlaylistDetailViewModel, PlaylistDetailViewModel.Factory>(
            creationCallback = { factory -> factory.create(key) }
        )
    val playlist by viewModel.playlist.collectAsStateWithLifecycle()
    val entries = viewModel.entries.collectAsStateWithLifecycle().value
    val deleted by viewModel.deleted.collectAsStateWithLifecycle()
    val mutating by viewModel.mutating.collectAsStateWithLifecycle()
    val title = playlist?.name ?: stringResource(R.string.playlist_default_name)
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val trackInspector = rememberTrackInspectorState(onOpenArtist = onOpenArtist)
    var menuExpanded by remember { mutableStateOf(false) }
    var showRenameDialog by rememberSaveable { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val canScroll by remember(listState) {
        derivedStateOf { listState.canScrollForward || listState.canScrollBackward }
    }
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
            val layoutDirection = LocalLayoutDirection.current
            val miniPlayerPadding = LocalMiniPlayerPadding.current
            val horizontalCutout = WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
            val entryKeys = remember(entries) {
                val seen = HashMap<String, Int>()
                entries.map { entry ->
                    val base = entry.trackFingerprint.ifBlank { entry.semanticKey }
                    val occurrence = seen.getOrDefault(base, 0)
                    seen[base] = occurrence + 1
                    "$base#$occurrence"
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(horizontalCutout),
                    contentPadding = PaddingValues(
                        start = innerPadding.calculateStartPadding(layoutDirection),
                        top = innerPadding.calculateTopPadding() + 8.dp,
                        end = innerPadding.calculateEndPadding(layoutDirection) +
                            if (canScroll) FAST_SCROLLBAR_TOUCH_GUTTER else 0.dp,
                        bottom = innerPadding.calculateBottomPadding() + miniPlayerPadding + 16.dp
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
                                text = pluralStringResource(
                                    R.plurals.playlist_summary,
                                    header.entryCount,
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
                        key = { index, _ -> entryKeys[index] },
                        contentType = { _, _ -> "track" }
                    ) { index, entry ->
                        PlaylistEntryRow(
                            entry = entry,
                            canMoveUp = !mutating && index > 0,
                            canMoveDown = !mutating && index < entries.lastIndex,
                            canRemove = !mutating,
                            onPlay = { viewModel.playEntry(entries, index) },
                            onMoveUp = { viewModel.moveEntry(entries, index, up = true) },
                            onMoveDown = { viewModel.moveEntry(entries, index, up = false) },
                            onRemove = { viewModel.removeEntry(entry, entries) },
                            onViewArtist = trackInspector::openArtist,
                            onViewAlbum = onOpenAlbum,
                            onManageLyrics = trackInspector::openLyricsManager,
                            onOpenTrackDetail = trackInspector::openTrackDetail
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
                    labelForIndex = { index ->
                        entries.getOrNull(index - 1)?.let { entry ->
                            entry.resolvedTrack?.title ?: entry.titleSnapshot
                        }
                    }
                )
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

    TrackInspectorHost(
        state = trackInspector,
        snackbarHostState = snackbarHostState
    )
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
    canRemove: Boolean,
    onPlay: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
    onViewArtist: (TrackArtistTargets) -> Unit,
    onViewAlbum: (String) -> Unit,
    onManageLyrics: (TrackSummary) -> Unit,
    onOpenTrackDetail: (TrackSummary) -> Unit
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
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                modifier = Modifier.widthIn(max = 280.dp)
            ) {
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
                    enabled = canRemove,
                    leadingIcon = {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_delete),
                            contentDescription = null
                        )
                    }
                )
                if (track != null) {
                    TrackInspectionMenuItems(
                        track = track,
                        onDismissMenu = { menuExpanded = false },
                        onViewArtist = onViewArtist,
                        onViewAlbum = { onViewAlbum(track.albumKey) },
                        onManageLyrics = { onManageLyrics(track) },
                        onOpenTrackDetail = { onOpenTrackDetail(track) }
                    )
                }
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
    val nameState = rememberTextFieldState(currentName)
    val name = nameState.text.toString()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.playlist_rename_title)) },
        text = {
            OutlinedTextField(
                state = nameState,
                label = { Text(stringResource(R.string.playlist_name_label)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = KeyboardActionHandler {
                    if (name.isNotBlank()) onConfirm(name.trim())
                },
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
