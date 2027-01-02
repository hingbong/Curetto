package app.curetto.player.feature.player

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.MarqueeText
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.model.PlayOrderMode
import app.curetto.player.core.model.SleepTimerState
import app.curetto.player.core.model.TrackSummary
import kotlinx.coroutines.launch

@StringRes
internal fun PlayOrderMode.displayLabelRes(): Int = when (this) {
    PlayOrderMode.SEQUENTIAL -> R.string.order_mode_sequential
    PlayOrderMode.SHUFFLE -> R.string.order_mode_shuffle
    PlayOrderMode.SMART_PICK -> R.string.order_mode_smart
}

/** Queue sheet listing the gateway queue; clicking an item calls `skipToQueueIndex`. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QueueBottomSheet(
    queue: List<TrackSummary>,
    currentIndex: Int,
    playOrderMode: PlayOrderMode,
    onDismiss: () -> Unit,
    onSelect: (Int, Long?, Long?) -> Unit,
    onRemove: (Int, Long?, Long?) -> Unit,
    onCyclePlayOrderMode: () -> Unit,
    onClear: () -> Unit,
    queueEntryIds: List<Long> = emptyList()
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    var confirmClear by remember(queue, queueEntryIds) { mutableStateOf(false) }
    val currentRow = currentIndex.takeIf { it in queue.indices }
    val listState = if (queue.isEmpty()) {
        null
    } else {
        rememberLazyListState(initialFirstVisibleItemIndex = currentRow ?: 0)
    }
    val modeToggleDescription = when (playOrderMode) {
        PlayOrderMode.SEQUENTIAL -> stringResource(R.string.order_desc_sequential)
        PlayOrderMode.SHUFFLE -> stringResource(R.string.order_desc_shuffle)
        PlayOrderMode.SMART_PICK -> stringResource(R.string.order_desc_smart)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.queue_title, queue.size),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    onClick = onCyclePlayOrderMode,
                    enabled = !closing,
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.semantics {
                        contentDescription = modeToggleDescription
                    }
                ) {
                    Text(
                        text = stringResource(playOrderMode.displayLabelRes()),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            if (listState != null) {
                if (currentRow != null) {
                    IconButton(
                        onClick = { scope.launch { listState.scrollToItem(currentRow) } },
                        enabled = !closing,
                        modifier = Modifier.testTag("queue_locate")
                    ) {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_my_location_rounded),
                            contentDescription = stringResource(
                                R.string.queue_locate,
                                currentRow + 1,
                                queue.size
                            )
                        )
                    }
                }
                IconButton(
                    onClick = { confirmClear = true },
                    enabled = !closing,
                    modifier = Modifier.testTag("queue_clear")
                ) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_delete),
                        contentDescription = stringResource(R.string.queue_clear_action)
                    )
                }
            }
        }
        if (listState == null) {
            Text(
                text = stringResource(R.string.queue_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        } else {
            var lastOrderMode by remember { mutableStateOf(playOrderMode) }
            LaunchedEffect(playOrderMode, currentIndex) {
                if (playOrderMode != lastOrderMode) {
                    lastOrderMode = playOrderMode
                    if (currentRow != null) {
                        listState.scrollToItem(currentRow)
                    }
                }
            }
            // Keys must not embed the index: removing a row would then re-key every row below it.
            val itemKeys = remember(queue, queueEntryIds) {
                val seen = HashMap<Long, Int>()
                val seenEntryIds = HashSet<Long>()
                queue.mapIndexed { index, track ->
                    val entryId = queueEntryIds.getOrNull(index) ?: 0L
                    if (entryId > 0L && seenEntryIds.add(entryId)) {
                        "entry_$entryId"
                    } else {
                        val occurrence = seen.getOrDefault(track.fileId, 0)
                        seen[track.fileId] = occurrence + 1
                        "${track.fileId}_$occurrence"
                    }
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .testTag("queue_list")
            ) {
                itemsIndexed(
                    items = queue,
                    key = { index, _ -> itemKeys[index] }
                ) { index, track ->
                    val isCurrent = index == currentIndex
                    val entryId = queueEntryIds.getOrNull(index)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("queue_row_$index")
                            .clickable(enabled = !closing) {
                                closing = true
                                // Select before hiding so queue mutations mid-animation cannot
                                // redirect this tap to a stale index.
                                onSelect(index, track.fileId, entryId)
                                scope.launch {
                                    try {
                                        sheetState.hide()
                                    } finally {
                                        onDismiss()
                                    }
                                }
                            }
                            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isCurrent) {
                            Icon(
                                painter = painterResource(DesignR.drawable.ic_music_note),
                                contentDescription = stringResource(R.string.now_playing_title),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Spacer(modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            if (isCurrent) {
                                MarqueeText(
                                    text = track.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                MarqueeText(
                                    text = formatArtistsLocalized(track),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = formatArtistsLocalized(track),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Text(
                            text = formatDurationMs(track.durationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(
                            onClick = { onRemove(index, track.fileId, entryId) },
                            enabled = !closing
                        ) {
                            Icon(
                                painter = painterResource(DesignR.drawable.ic_close),
                                contentDescription = stringResource(
                                    R.string.queue_remove,
                                    track.title,
                                    index + 1
                                )
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        if (confirmClear) {
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text(stringResource(R.string.queue_clear_title)) },
                text = {
                    Text(
                        text = stringResource(R.string.queue_clear_message),
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (!closing) {
                                closing = true
                                confirmClear = false
                                onClear()
                                onDismiss()
                            }
                        },
                        modifier = Modifier.testTag("queue_clear_confirm")
                    ) {
                        Text(stringResource(R.string.queue_clear))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { confirmClear = false },
                        modifier = Modifier.testTag("queue_clear_cancel")
                    ) {
                        Text(stringResource(DesignR.string.action_cancel))
                    }
                }
            )
        }
    }
}

/** Sleep timer dialog with minute presets, "stop after current track" and cancel. */
@Composable
internal fun SleepTimerDialog(
    sleepTimer: SleepTimerState,
    onDismiss: () -> Unit,
    onSetMinutes: (Int) -> Unit,
    onStopAfterCurrentTrack: () -> Unit,
    onCancel: () -> Unit
) {
    var custom by rememberSaveable { mutableStateOf(false) }
    if (custom) {
        CustomSleepDialog(onSetMinutes = onSetMinutes, onBack = { custom = false })
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sleep_timer_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = when {
                        sleepTimer.stopAfterCurrentTrack ->
                            stringResource(R.string.sleep_timer_status_stop_after_track)
                        sleepTimer.isActive -> stringResource(
                            R.string.sleep_timer_status_remaining,
                            formatDurationMs(sleepTimer.remainingMs)
                        )
                        else -> stringResource(R.string.sleep_timer_status_idle)
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SleepMinutesButton(
                        minutes = 15,
                        onClick = { onSetMinutes(15) },
                        modifier = Modifier.weight(1f)
                    )
                    SleepMinutesButton(
                        minutes = 30,
                        onClick = { onSetMinutes(30) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SleepMinutesButton(
                        minutes = 45,
                        onClick = { onSetMinutes(45) },
                        modifier = Modifier.weight(1f)
                    )
                    SleepMinutesButton(
                        minutes = 60,
                        onClick = { onSetMinutes(60) },
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedButton(
                    onClick = { custom = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sleep_custom")
                ) {
                    Text(stringResource(R.string.sleep_timer_custom))
                }
                OutlinedButton(
                    onClick = onStopAfterCurrentTrack,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.sleep_timer_stop_after_track))
                }
                if (sleepTimer.isActive) {
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.sleep_timer_cancel))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(DesignR.string.action_close)) }
        }
    )
}

@Composable
private fun SleepMinutesButton(minutes: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalButton(onClick = onClick, modifier = modifier) {
        Text(stringResource(R.string.sleep_timer_minutes, minutes))
    }
}
