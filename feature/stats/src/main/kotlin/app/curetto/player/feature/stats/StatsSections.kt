package app.curetto.player.feature.stats

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.SectionHeader
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.model.RankedAlbumStat
import app.curetto.player.core.model.RankedArtistStat
import app.curetto.player.core.model.RankedTrackStat
import app.curetto.player.core.model.RecapReport
import app.curetto.player.core.model.StatsPeriod
import java.time.ZoneOffset

@Composable
internal fun PeriodSelector(
    selectedPeriod: StatsPeriod,
    onSelectPeriod: (StatsPeriod) -> Unit,
    onCustomClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selectedPeriod == StatsPeriod.Last7Days,
            onClick = { onSelectPeriod(StatsPeriod.Last7Days) },
            label = { Text(text = stringResource(R.string.period_last_7_days)) },
            modifier = Modifier.testTag("stats_period_7d_chip")
        )
        FilterChip(
            selected = selectedPeriod == StatsPeriod.ThisMonth,
            onClick = { onSelectPeriod(StatsPeriod.ThisMonth) },
            label = { Text(text = stringResource(R.string.period_this_month)) },
            modifier = Modifier.testTag("stats_period_month_chip")
        )
        FilterChip(
            selected = selectedPeriod == StatsPeriod.ThisYear,
            onClick = { onSelectPeriod(StatsPeriod.ThisYear) },
            label = { Text(text = stringResource(R.string.period_this_year)) },
            modifier = Modifier.testTag("stats_period_year_chip")
        )
        FilterChip(
            selected = selectedPeriod == StatsPeriod.AllTime,
            onClick = { onSelectPeriod(StatsPeriod.AllTime) },
            label = { Text(text = stringResource(R.string.period_all_time)) },
            modifier = Modifier.testTag("stats_period_all_chip")
        )
        FilterChip(
            selected = selectedPeriod is StatsPeriod.Custom,
            onClick = onCustomClick,
            label = { Text(text = stringResource(R.string.period_custom)) },
            modifier = Modifier.testTag("stats_period_custom_chip")
        )
    }
}

@Composable
internal fun CustomRangeDialog(
    initialStartUtcMillis: Long?,
    initialEndUtcMillis: Long?,
    onDismiss: () -> Unit,
    onConfirm: (startUtcMillis: Long, endUtcMillis: Long) -> Unit
) {
    val pickerState = rememberDateRangePickerState(
        initialSelectedStartDateMillis = initialStartUtcMillis,
        initialSelectedEndDateMillis = initialEndUtcMillis
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            val start = pickerState.selectedStartDateMillis
            val end = pickerState.selectedEndDateMillis
            TextButton(
                enabled = start != null && end != null,
                onClick = {
                    if (start != null && end != null) {
                        onConfirm(start, end)
                    }
                }
            ) {
                Text(text = stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(DesignR.string.action_cancel))
            }
        }
    ) {
        DateRangePicker(
            state = pickerState,
            headline = {
                CustomRangeHeadline(
                    startUtcMillis = pickerState.selectedStartDateMillis,
                    endUtcMillis = pickerState.selectedEndDateMillis,
                    modifier = Modifier.padding(start = 24.dp, end = 12.dp, bottom = 12.dp)
                )
            },
            modifier = Modifier.heightIn(max = 500.dp)
        )
    }
}

@Composable
private fun CustomRangeHeadline(
    startUtcMillis: Long?,
    endUtcMillis: Long?,
    modifier: Modifier = Modifier
) {
    val placeholder = stringResource(R.string.empty_value)
    val label = when {
        startUtcMillis != null && endUtcMillis != null -> {
            val start = minOf(startUtcMillis, endUtcMillis)
            val end = maxOf(startUtcMillis, endUtcMillis)
            customRangeLabel(StatsPeriod.Custom(start, end), ZoneOffset.UTC)
        }
        startUtcMillis != null -> {
            val startLabel = customRangeLabel(
                StatsPeriod.Custom(startUtcMillis, startUtcMillis),
                ZoneOffset.UTC
            )
            "$startLabel - $placeholder"
        }
        endUtcMillis != null -> {
            val endLabel = customRangeLabel(
                StatsPeriod.Custom(endUtcMillis, endUtcMillis),
                ZoneOffset.UTC
            )
            "$placeholder - $endLabel"
        }
        else -> stringResource(R.string.period_custom)
    }
    Text(
        text = label,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
internal fun EmptyStatsCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                painter = painterResource(DesignR.drawable.ic_music_note),
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.empty_stats_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(R.string.empty_stats_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
internal fun SummarySection(report: RecapReport) {
    val peakHour = if (report.peakHourRangeLabel.isBlank()) {
        stringResource(R.string.empty_value)
    } else {
        report.peakHourRangeLabel
    }
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricCard(
                title = stringResource(R.string.metric_total_listening),
                value = formatDurationMs(report.totalListenedMs),
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                title = stringResource(R.string.metric_valid_plays),
                value = stringResource(R.string.plays_count, report.totalValidPlays),
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricCard(
                title = stringResource(R.string.metric_hires_ratio),
                value = formatHiResRatio(report.hiResPlayRatio),
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                title = stringResource(R.string.metric_peak_hour),
                value = peakHour,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            text = stringResource(
                R.string.summary_distinct_tracks,
                report.distinctTracksPlayed
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MetricCard(title: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun TopTracksSection(tracks: List<RankedTrackStat>) {
    Column {
        SectionHeader(
            title = stringResource(R.string.section_top_tracks),
            subtitle = stringResource(R.string.section_top_tracks_subtitle)
        )
        if (tracks.isEmpty()) {
            EmptySectionCard(text = stringResource(R.string.empty_top_tracks))
        } else {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    tracks.take(5).forEachIndexed { index, stat ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                        TopTrackRow(rank = index + 1, stat = stat)
                    }
                }
            }
        }
    }
}

@Composable
private fun TopTrackRow(rank: Int, stat: RankedTrackStat) {
    val resolved = stat.resolvedTrack
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (resolved == null) 0.55f else 1f)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = rank.toString(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(24.dp)
        )
        CurettoArtwork(
            contentUri = resolved?.contentUri,
            albumKey = resolved?.albumKey.orEmpty(),
            contentDescription = null,
            modifier = Modifier.size(44.dp),
            shape = RoundedCornerShape(8.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = localizedTrackTitle(stat.title),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = localizedArtistName(stat.artistDisplay),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (resolved == null) {
                Text(
                    text = stringResource(R.string.track_file_missing),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = stringResource(R.string.plays_count, stat.validPlayCount),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1
            )
            Text(
                text = formatDurationMs(stat.totalListenedMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun TopArtistsSection(artists: List<RankedArtistStat>) {
    Column {
        SectionHeader(title = stringResource(R.string.section_top_artists))
        if (artists.isEmpty()) {
            EmptySectionCard(text = stringResource(R.string.empty_top_artists))
        } else {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    artists.take(5).forEachIndexed { index, stat ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                        TopArtistRow(rank = index + 1, stat = stat)
                    }
                }
            }
        }
    }
}

@Composable
private fun TopArtistRow(rank: Int, stat: RankedArtistStat) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = rank.toString(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(24.dp)
        )
        CurettoArtwork(
            contentUri = stat.artworkUri,
            albumKey = stat.artistName,
            contentDescription = null,
            modifier = Modifier.size(40.dp),
            shape = CircleShape
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = localizedArtistName(stat.artistName),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(
                    R.string.artist_plays_summary,
                    stat.validPlayCount,
                    formatDurationMs(stat.totalListenedMs)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun TopAlbumsSection(albums: List<RankedAlbumStat>) {
    Column {
        SectionHeader(
            title = stringResource(R.string.section_top_albums),
            subtitle = stringResource(R.string.section_top_albums_subtitle)
        )
        if (albums.isEmpty()) {
            EmptySectionCard(text = stringResource(R.string.empty_top_albums))
        } else {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    albums.take(3).forEachIndexed { index, stat ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                        TopAlbumRow(rank = index + 1, stat = stat)
                    }
                }
            }
        }
    }
}

@Composable
private fun TopAlbumRow(rank: Int, stat: RankedAlbumStat) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = rank.toString(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(24.dp)
        )
        CurettoArtwork(
            contentUri = stat.artworkUri,
            albumKey = stat.albumKey,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(8.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = localizedAlbumName(stat.albumName),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = localizedArtistName(stat.artistDisplay),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(
                    R.string.album_summary,
                    stat.distinctTracksPlayed,
                    stat.validPlayCount
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = formatDurationMs(stat.totalListenedMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1
        )
    }
}

@Composable
private fun EmptySectionCard(text: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
    }
}

@Composable
internal fun PosterSection(
    report: RecapReport,
    periodLabel: String,
    layer: GraphicsLayer,
    exporting: Boolean,
    onSave: () -> Unit,
    onShare: () -> Unit
) {
    Column {
        SectionHeader(
            title = stringResource(R.string.section_poster_title),
            subtitle = stringResource(R.string.section_poster_subtitle)
        )
        RecapPoster(
            report = report,
            periodLabel = periodLabel,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                }
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onSave,
                enabled = !exporting,
                modifier = Modifier
                    .weight(1f)
                    .testTag("stats_poster_save_button")
            ) {
                Text(text = stringResource(R.string.poster_save_button))
            }
            OutlinedButton(
                onClick = onShare,
                enabled = !exporting,
                modifier = Modifier
                    .weight(1f)
                    .testTag("stats_poster_share_button")
            ) {
                Text(text = stringResource(R.string.poster_share_button))
            }
        }
        if (exporting) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.poster_generating),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}
