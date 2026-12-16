package app.curetto.player.feature.stats

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.SectionHeader
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.model.RankedAlbumStat
import app.curetto.player.core.model.RankedArtistStat
import app.curetto.player.core.model.RankedTrackStat
import app.curetto.player.core.model.RecapReport
import app.curetto.player.core.model.StatsPeriod
import kotlinx.coroutines.launch

/**
 * Listening statistics destination: period switcher, recap metric cards, Top 5 tracks/artists,
 * Top 3 albums and a 9:16 share poster preview with gallery export and system sharing.
 */
@Composable
fun StatsScreen(modifier: Modifier = Modifier) {
    val viewModel: StatsViewModel = hiltViewModel()
    val selectedPeriod by viewModel.selectedPeriod.collectAsStateWithLifecycle()
    val report by viewModel.report.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val posterLayer = rememberGraphicsLayer()

    var exportInProgress by remember { mutableStateOf(false) }
    var showCustomRangeDialog by rememberSaveable { mutableStateOf(false) }
    var customStartUtcMillis by rememberSaveable { mutableStateOf<Long?>(null) }
    var customEndUtcMillis by rememberSaveable { mutableStateOf<Long?>(null) }

    fun startPosterExport(share: Boolean) {
        if (exportInProgress) return
        exportInProgress = true
        scope.launch {
            val result = runCatching {
                val bitmap = posterLayer.toImageBitmap().asAndroidBitmap()
                if (share) {
                    shareRecapPoster(context, bitmap)
                } else {
                    saveRecapPosterToGallery(context, bitmap)
                }
            }
            exportInProgress = false
            val message = result.fold(
                onSuccess = {
                    if (share) {
                        UiText.StringResource(R.string.poster_share_ready)
                    } else {
                        UiText.StringResource(R.string.poster_saved)
                    }
                },
                onFailure = { error ->
                    val reason = error.message
                        ?: UiText.StringResource(R.string.unknown_error)
                    if (share) {
                        UiText.StringResource(R.string.share_failed, reason)
                    } else {
                        UiText.StringResource(R.string.save_failed, reason)
                    }
                }
            )
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }

    if (showCustomRangeDialog) {
        CustomRangeDialog(
            initialStartUtcMillis = customStartUtcMillis,
            initialEndUtcMillis = customEndUtcMillis,
            onDismiss = { showCustomRangeDialog = false },
            onConfirm = { startUtcMillis, endUtcMillis ->
                customStartUtcMillis = startUtcMillis
                customEndUtcMillis = endUtcMillis
                viewModel.selectPeriod(
                    customPeriodFromPickerSelection(startUtcMillis, endUtcMillis)
                )
                showCustomRangeDialog = false
            }
        )
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item(key = "header") {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.stats_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.stats_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item(key = "period") {
                PeriodSelector(
                    selectedPeriod = selectedPeriod,
                    onSelectPeriod = viewModel::selectPeriod,
                    onCustomClick = { showCustomRangeDialog = true }
                )
            }
            val currentReport = report
            when {
                currentReport == null -> {
                    item(key = "loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }
                !currentReport.hasListeningData() -> {
                    item(key = "empty") {
                        EmptyStatsCard()
                    }
                }
                else -> {
                    item(key = "summary") {
                        SummarySection(report = currentReport)
                    }
                    item(key = "tracks") {
                        TopTracksSection(tracks = currentReport.topTracks)
                    }
                    item(key = "artists") {
                        TopArtistsSection(artists = currentReport.topArtists)
                    }
                    item(key = "albums") {
                        TopAlbumsSection(albums = currentReport.topAlbums)
                    }
                    item(key = "poster") {
                        PosterSection(
                            report = currentReport,
                            periodLabel = periodLabel(selectedPeriod),
                            layer = posterLayer,
                            exporting = exportInProgress,
                            onSave = { startPosterExport(share = false) },
                            onShare = { startPosterExport(share = true) }
                        )
                    }
                }
            }
        }
    }
}

private fun RecapReport.hasListeningData(): Boolean =
    totalValidPlays > 0 || totalListenedMs > 0L || topTracks.isNotEmpty()

@Composable
private fun PeriodSelector(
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
            label = { Text(text = stringResource(R.string.period_last_7_days)) }
        )
        FilterChip(
            selected = selectedPeriod == StatsPeriod.ThisMonth,
            onClick = { onSelectPeriod(StatsPeriod.ThisMonth) },
            label = { Text(text = stringResource(R.string.period_this_month)) }
        )
        FilterChip(
            selected = selectedPeriod == StatsPeriod.ThisYear,
            onClick = { onSelectPeriod(StatsPeriod.ThisYear) },
            label = { Text(text = stringResource(R.string.period_this_year)) }
        )
        FilterChip(
            selected = selectedPeriod == StatsPeriod.AllTime,
            onClick = { onSelectPeriod(StatsPeriod.AllTime) },
            label = { Text(text = stringResource(R.string.period_all_time)) }
        )
        FilterChip(
            selected = selectedPeriod is StatsPeriod.Custom,
            onClick = onCustomClick,
            label = { Text(text = stringResource(R.string.period_custom)) }
        )
    }
}

@Composable
private fun CustomRangeDialog(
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
            modifier = Modifier.heightIn(max = 500.dp)
        )
    }
}

@Composable
private fun EmptyStatsCard() {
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
                imageVector = Icons.Filled.MusicNote,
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
private fun SummarySection(report: RecapReport) {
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
private fun TopTracksSection(tracks: List<RankedTrackStat>) {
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
private fun TopArtistsSection(artists: List<RankedArtistStat>) {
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
private fun TopAlbumsSection(albums: List<RankedAlbumStat>) {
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
private fun PosterSection(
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
                modifier = Modifier.weight(1f)
            ) {
                Text(text = stringResource(R.string.poster_save_button))
            }
            OutlinedButton(
                onClick = onShare,
                enabled = !exporting,
                modifier = Modifier.weight(1f)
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
