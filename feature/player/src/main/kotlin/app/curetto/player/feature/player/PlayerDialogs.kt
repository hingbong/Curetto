package app.curetto.player.feature.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.MarqueeText
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.designsystem.format.formatAudioSpec
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.format.formatSampleRateKHz
import app.curetto.player.core.model.AudioOutputInfo
import app.curetto.player.core.model.LyricsSource
import app.curetto.player.core.model.PlayOrderMode
import app.curetto.player.core.model.SleepTimerState
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackSummary
import java.util.Locale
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

/** Read-only technical details for the currently playing track. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrackDetailBottomSheet(
    detail: TrackDetail,
    audioOutput: AudioOutputInfo?,
    onDismiss: () -> Unit,
    onOpenLyricsManager: () -> Unit = {}
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val track = detail.summary
    val fingerprintLabel = stringResource(R.string.track_detail_fingerprint)
    val sortKeyLabel = stringResource(R.string.track_detail_sort_key)
    val artistSortKeyLabel = stringResource(R.string.track_detail_artist_sort_key)
    val semanticKeyLabel = stringResource(R.string.track_detail_semantic_key)
    val notSet = stringResource(R.string.track_detail_not_set)
    val tapToCopy = stringResource(R.string.track_detail_tap_to_copy)

    fun copyValue(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
    }

    val sortKey = track.sortKey?.takeIf { it.isNotBlank() }
    val artistSortKey = track.artistSortKey?.takeIf { it.isNotBlank() }
    val semanticKey = track.semanticKey.takeIf { it.isNotBlank() }
    val lyricsInfo = detail.lyricsInfo
    val embeddedFormat = embeddedLyricsFormatLabel(track.format)
    val lyricsSourceValue = when (lyricsInfo.source) {
        LyricsSource.EXTERNAL_LRC -> stringResource(R.string.track_detail_lyrics_external)
        LyricsSource.EXTERNAL_TTML -> stringResource(R.string.track_detail_lyrics_external_ttml)
        LyricsSource.EXTERNAL_TXT -> stringResource(R.string.track_detail_lyrics_external_txt)
        LyricsSource.EMBEDDED -> if (embeddedFormat != null) {
            stringResource(R.string.track_detail_lyrics_embedded_format, embeddedFormat)
        } else {
            stringResource(R.string.track_detail_lyrics_embedded)
        }
        LyricsSource.NONE -> stringResource(R.string.track_detail_lyrics_none)
    }
    val isExternalLyrics = lyricsInfo.source == LyricsSource.EXTERNAL_LRC ||
        lyricsInfo.source == LyricsSource.EXTERNAL_TTML ||
        lyricsInfo.source == LyricsSource.EXTERNAL_TXT
    val lyricsTapToManage = stringResource(R.string.track_detail_lyrics_tap_to_manage)
    val lyricsBaseHint = when {
        isExternalLyrics && lyricsInfo.hasEmbeddedLyrics ->
            stringResource(R.string.track_detail_lyrics_external_priority_hint)
        lyricsInfo.source == LyricsSource.EMBEDDED && lyricsInfo.hasExternalLrc ->
            stringResource(R.string.track_detail_lyrics_external_fallback_hint)
        lyricsInfo.source == LyricsSource.NONE && lyricsInfo.hasExternalLrc ->
            stringResource(R.string.track_detail_lyrics_external_unavailable_hint)
        else -> null
    }
    val lyricsHint = if (lyricsBaseHint != null) {
        "$lyricsBaseHint · $lyricsTapToManage"
    } else {
        lyricsTapToManage
    }
    val albumLabel = stringResource(R.string.track_detail_album)
    val yearLabel = stringResource(R.string.track_detail_year)
    val trackNumberLabel = stringResource(R.string.track_detail_track_number)
    val discNumberLabel = stringResource(R.string.track_detail_disc_number)
    val formatLabel = stringResource(R.string.track_detail_format)
    val audioSpecLabel = stringResource(R.string.track_detail_audio_spec)
    val sampleRateLabel = stringResource(R.string.track_detail_sample_rate)
    val bitDepthLabel = stringResource(R.string.track_detail_bit_depth)
    val bitDepthValue = pluralStringResource(
        R.plurals.track_detail_bit_depth_value,
        track.bitDepth,
        track.bitDepth
    )
    val bitRateLabel = stringResource(R.string.track_detail_bitrate)
    val kbps = bitrateKbps(track.bitRate)
    val bitRateValue = stringResource(R.string.track_detail_bitrate_value, kbps)
    val outputLabel = stringResource(R.string.track_detail_audio_output)
    val outputOffloadLabel = stringResource(R.string.track_detail_output_offload)
    val outputChannelCount = audioOutput?.channelCount ?: 0
    val outputChannelLabel = when {
        outputChannelCount <= 0 -> null
        outputChannelCount == 1 -> stringResource(R.string.track_detail_output_mono)
        outputChannelCount == 2 -> stringResource(R.string.track_detail_output_stereo)
        else -> stringResource(R.string.track_detail_output_channels, outputChannelCount)
    }
    val outputValue = audioOutput?.let { info ->
        buildList {
            if (info.isOffload) add(outputOffloadLabel)
            if (info.encoding.isNotBlank()) add(info.encoding)
            formatSampleRateKHz(info.sampleRateHz)?.let(::add)
            outputChannelLabel?.let(::add)
        }.joinToString(" · ")
    }.orEmpty()
    val outputHint = when {
        audioOutput == null || !audioOutput.isOffload -> null
        audioOutput.isSleepingForOffload ->
            stringResource(R.string.track_detail_output_offload_sleeping)
        else -> stringResource(R.string.track_detail_output_offload_active)
    }
    val fileSizeLabel = stringResource(R.string.track_detail_file_size)
    val pathLabel = stringResource(R.string.track_detail_path)
    val lyricsSourceLabel = stringResource(R.string.track_detail_lyrics_source)
    val labels = listOf(
        albumLabel,
        yearLabel,
        trackNumberLabel,
        discNumberLabel,
        formatLabel,
        audioSpecLabel,
        sampleRateLabel,
        bitDepthLabel,
        bitDepthValue,
        bitRateLabel,
        bitRateValue,
        outputLabel,
        outputValue,
        outputHint,
        fileSizeLabel,
        pathLabel,
        lyricsSourceLabel,
        lyricsSourceValue,
        lyricsHint,
        sortKeyLabel,
        artistSortKeyLabel,
        semanticKeyLabel,
        fingerprintLabel,
        notSet,
        tapToCopy
    )
    val rows = remember(detail, audioOutput, context, labels, onOpenLyricsManager) {
        buildList {
            if (track.albumName.isNotBlank()) {
                add(TrackDetailItem("album", albumLabel, track.albumName))
            }
            track.year?.let { year ->
                add(TrackDetailItem("year", yearLabel, year.toString()))
            }
            track.trackNumber?.let { trackNumber ->
                add(TrackDetailItem("track_number", trackNumberLabel, trackNumber.toString()))
            }
            track.discNumber?.let { discNumber ->
                add(TrackDetailItem("disc_number", discNumberLabel, discNumber.toString()))
            }
            if (track.format.isNotBlank()) {
                add(
                    TrackDetailItem(
                        "format",
                        formatLabel,
                        track.format.trim().uppercase(Locale.ROOT)
                    )
                )
            }
            val audioSpec = formatAudioSpec(track)
            if (audioSpec.isNotEmpty()) {
                add(TrackDetailItem("audio_spec", audioSpecLabel, audioSpec))
            }
            formatSampleRateKHz(track.sampleRate)?.let { sampleRate ->
                add(TrackDetailItem("sample_rate", sampleRateLabel, sampleRate))
            }
            if (track.bitDepth > 0) {
                add(TrackDetailItem("bit_depth", bitDepthLabel, bitDepthValue))
            }
            if (kbps > 0) {
                add(TrackDetailItem("bitrate", bitRateLabel, bitRateValue))
            }
            if (outputValue.isNotEmpty()) {
                add(
                    TrackDetailItem(
                        "audio_output",
                        outputLabel,
                        outputValue,
                        hint = outputHint
                    )
                )
            }
            if (detail.sizeBytes > 0L) {
                add(
                    TrackDetailItem(
                        "file_size",
                        fileSizeLabel,
                        Formatter.formatShortFileSize(context, detail.sizeBytes)
                    )
                )
            }
            val fullPath = joinTrackPath(track.relativePath, track.fileName)
            add(
                TrackDetailItem(
                    "path",
                    pathLabel,
                    fullPath
                )
            )
            add(
                TrackDetailItem(
                    "lyrics_source",
                    lyricsSourceLabel,
                    lyricsSourceValue,
                    hint = lyricsHint,
                    onClick = onOpenLyricsManager
                )
            )
            add(
                TrackDetailItem(
                    "title_sort_key",
                    sortKeyLabel,
                    sortKey ?: notSet,
                    hint = if (sortKey != null) tapToCopy else null,
                    onClick = sortKey?.let { value -> { copyValue(sortKeyLabel, value) } }
                )
            )
            add(
                TrackDetailItem(
                    "artist_sort_key",
                    artistSortKeyLabel,
                    artistSortKey ?: notSet,
                    hint = if (artistSortKey != null) tapToCopy else null,
                    onClick = artistSortKey?.let { value ->
                        { copyValue(artistSortKeyLabel, value) }
                    }
                )
            )
            add(
                TrackDetailItem(
                    "semantic_key",
                    semanticKeyLabel,
                    semanticKey ?: notSet,
                    hint = if (semanticKey != null) tapToCopy else null,
                    onClick = semanticKey?.let { value ->
                        { copyValue(semanticKeyLabel, value) }
                    }
                )
            )
            if (track.trackFingerprint.isNotBlank()) {
                add(
                    TrackDetailItem(
                        "fingerprint",
                        fingerprintLabel,
                        track.trackFingerprint,
                        hint = tapToCopy,
                        onClick = {
                            copyValue(fingerprintLabel, track.trackFingerprint)
                        }
                    )
                )
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = formatArtistsLocalized(track),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            items(items = rows, key = { it.key }) { row ->
                TrackDetailRow(
                    label = row.label,
                    value = row.value,
                    hint = row.hint,
                    onClick = row.onClick
                )
            }
        }
    }
}

private data class TrackDetailItem(
    val key: String,
    val label: String,
    val value: String,
    val hint: String? = null,
    val onClick: (() -> Unit)? = null
)

@Composable
private fun TrackDetailRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    onClick: (() -> Unit)? = null
) {
    val rowModifier = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
    } else {
        modifier.fillMaxWidth()
    }
    Column(modifier = rowModifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium
        )
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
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
