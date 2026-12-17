package app.curetto.player.feature.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.designsystem.format.formatAudioSpec
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.format.formatSampleRateKHz
import app.curetto.player.core.model.PlayOrderMode
import app.curetto.player.core.model.SleepTimerState
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackSummary
import java.util.Locale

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
    onSelect: (Int) -> Unit,
    onRemove: (Int) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
            Text(
                text = stringResource(R.string.queue_title, queue.size),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                Text(
                    text = stringResource(playOrderMode.displayLabelRes()),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        if (queue.isEmpty()) {
            Text(
                text = stringResource(R.string.queue_empty),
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
                itemsIndexed(
                    items = queue,
                    key = { index, track -> "${index}_${track.fileId}" }
                ) { index, track ->
                    val isCurrent = index == currentIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(index) }
                            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isCurrent) {
                            Icon(
                                imageVector = Icons.Filled.MusicNote,
                                contentDescription = stringResource(R.string.now_playing_title),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Spacer(modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (isCurrent) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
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
                        Text(
                            text = formatDurationMs(track.durationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(onClick = { onRemove(index) }) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.queue_remove)
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

/** Read-only technical details for the currently playing track. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrackDetailBottomSheet(detail: TrackDetail, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val track = detail.summary
    val fingerprintLabel = stringResource(R.string.track_detail_fingerprint)
    val copyFingerprint: () -> Unit = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(
            ClipData.newPlainText(fingerprintLabel, track.trackFingerprint)
        )
        Toast.makeText(
            context,
            R.string.track_detail_fingerprint_copied,
            Toast.LENGTH_SHORT
        ).show()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.headlineSmall
            )
            Text(
                text = formatArtistsLocalized(track),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            if (track.albumName.isNotBlank()) {
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_album),
                    value = track.albumName
                )
            }
            track.year?.let { year ->
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_year),
                    value = year.toString()
                )
            }
            track.trackNumber?.let { trackNumber ->
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_track_number),
                    value = trackNumber.toString()
                )
            }
            track.discNumber?.let { discNumber ->
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_disc_number),
                    value = discNumber.toString()
                )
            }
            if (track.format.isNotBlank()) {
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_format),
                    value = track.format.trim().uppercase(Locale.ROOT)
                )
            }
            val audioSpec = formatAudioSpec(track)
            if (audioSpec.isNotEmpty()) {
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_audio_spec),
                    value = audioSpec
                )
            }
            formatSampleRateKHz(track.sampleRate)?.let { sampleRate ->
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_sample_rate),
                    value = sampleRate
                )
            }
            if (track.bitDepth > 0) {
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_bit_depth),
                    value = stringResource(
                        R.string.track_detail_bit_depth_value,
                        track.bitDepth
                    )
                )
            }
            if (track.bitRate > 0) {
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_bitrate),
                    value = stringResource(
                        R.string.track_detail_bitrate_value,
                        track.bitRate / 1000
                    )
                )
            }
            if (detail.sizeBytes > 0L) {
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_file_size),
                    value = Formatter.formatShortFileSize(context, detail.sizeBytes)
                )
            }
            TrackDetailRow(
                label = stringResource(R.string.track_detail_path),
                value = track.relativePath + track.fileName
            )
            TrackDetailRow(
                label = stringResource(R.string.track_detail_lyrics_source),
                value = when {
                    !detail.externalLrcUri.isNullOrBlank() ->
                        stringResource(R.string.track_detail_lyrics_external)
                    !detail.embeddedLyrics.isNullOrBlank() ->
                        stringResource(R.string.track_detail_lyrics_embedded)
                    else -> stringResource(R.string.track_detail_lyrics_none)
                }
            )
            if (track.trackFingerprint.isNotBlank()) {
                TrackDetailRow(
                    label = stringResource(R.string.track_detail_fingerprint),
                    value = track.trackFingerprint,
                    hint = stringResource(R.string.track_detail_tap_to_copy),
                    onClick = copyFingerprint
                )
            }
        }
    }
}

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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sleep_timer_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
