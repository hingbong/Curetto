package app.curetto.player.core.designsystem.component

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.designsystem.format.formatAudioSpec
import app.curetto.player.core.designsystem.format.formatSampleRateKHz
import app.curetto.player.core.model.AudioOutputInfo
import app.curetto.player.core.model.LyricsSource
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.embeddedLyricsFormatLabel
import java.util.Locale

/** Rounds bits-per-second to kbps without Int overflow; returns 0 for non-positive inputs. */
fun bitrateKbps(bitRate: Int): Int =
    if (bitRate > 0) ((bitRate.toLong() + 500L) / 1000L).toInt() else 0

/** Joins a relative directory and filename, inserting a `/` separator when missing. */
fun joinTrackPath(relativePath: String, fileName: String): String =
    if (relativePath.isNotEmpty() && !relativePath.endsWith('/')) {
        "$relativePath/$fileName"
    } else {
        relativePath + fileName
    }

/** Read-only technical details bottom sheet shared by Now Playing and library screens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackDetailBottomSheet(
    detail: TrackDetail,
    onDismiss: () -> Unit,
    audioOutput: AudioOutputInfo? = null,
    onOpenLyricsManager: (() -> Unit)? = null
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
        lyricsInfo.isManualSelection -> null
        isExternalLyrics && lyricsInfo.hasEmbeddedLyrics ->
            stringResource(R.string.track_detail_lyrics_external_priority_hint)
        lyricsInfo.source == LyricsSource.EMBEDDED && lyricsInfo.hasExternalLrc ->
            stringResource(R.string.track_detail_lyrics_external_fallback_hint)
        lyricsInfo.source == LyricsSource.NONE && lyricsInfo.hasExternalLrc ->
            stringResource(R.string.track_detail_lyrics_external_unavailable_hint)
        else -> null
    }
    val lyricsHint = if (onOpenLyricsManager != null) {
        if (lyricsBaseHint != null) {
            "$lyricsBaseHint · $lyricsTapToManage"
        } else {
            lyricsTapToManage
        }
    } else {
        lyricsBaseHint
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
