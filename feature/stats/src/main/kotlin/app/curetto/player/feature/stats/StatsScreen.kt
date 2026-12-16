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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.component.SectionHeader
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.CurettoArtwork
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
                        "已生成分享海报"
                    } else {
                        "海报已保存到相册 Pictures/Curetto"
                    }
                },
                onFailure = { error ->
                    val reason = error.message ?: "未知错误"
                    if (share) "分享失败：$reason" else "保存失败：$reason"
                }
            )
            snackbarHostState.showSnackbar(message)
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
                        text = "统计",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "回顾你的聆听记录",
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
            label = { Text(text = "7天") }
        )
        FilterChip(
            selected = selectedPeriod == StatsPeriod.ThisMonth,
            onClick = { onSelectPeriod(StatsPeriod.ThisMonth) },
            label = { Text(text = "本月") }
        )
        FilterChip(
            selected = selectedPeriod == StatsPeriod.ThisYear,
            onClick = { onSelectPeriod(StatsPeriod.ThisYear) },
            label = { Text(text = "今年") }
        )
        FilterChip(
            selected = selectedPeriod == StatsPeriod.AllTime,
            onClick = { onSelectPeriod(StatsPeriod.AllTime) },
            label = { Text(text = "全部") }
        )
        FilterChip(
            selected = selectedPeriod is StatsPeriod.Custom,
            onClick = onCustomClick,
            label = { Text(text = "自定义") }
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
                Text(text = "确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "取消")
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
                text = "暂无播放记录",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "播放歌曲后，这里会生成你的聆听回顾与分享海报。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SummarySection(report: RecapReport) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricCard(
                title = "总聆听时长",
                value = formatDurationMs(report.totalListenedMs),
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                title = "有效播放",
                value = "${report.totalValidPlays} 次",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricCard(
                title = "Hi-Res 占比",
                value = formatHiResRatio(report.hiResPlayRatio),
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                title = "最常听时段",
                value = report.peakHourRangeLabel.ifBlank { "—" },
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            text = "共播放 ${report.distinctTracksPlayed} 首不同曲目",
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
            title = "Top 5 单曲",
            subtitle = "按有效播放次数排序"
        )
        if (tracks.isEmpty()) {
            EmptySectionCard(text = "暂无歌曲排行")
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
                text = stat.title.ifBlank { "未知曲目" },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stat.artistDisplay.ifBlank { "未知艺人" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (resolved == null) {
                Text(
                    text = "本地文件未找到",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "${stat.validPlayCount} 次",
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
        SectionHeader(title = "Top 5 艺人")
        if (artists.isEmpty()) {
            EmptySectionCard(text = "暂无艺人排行")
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
                text = stat.artistName.ifBlank { "未知艺人" },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${stat.validPlayCount} 次有效播放 · " +
                    formatDurationMs(stat.totalListenedMs),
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
            title = "Top 3 专辑",
            subtitle = "按累计有效播放时长排序"
        )
        if (albums.isEmpty()) {
            EmptySectionCard(text = "暂无专辑排行")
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
                text = stat.albumName.ifBlank { "未知专辑" },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stat.artistDisplay.ifBlank { "未知艺人" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${stat.distinctTracksPlayed} 首曲目 · ${stat.validPlayCount} 次播放",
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
            title = "分享海报",
            subtitle = "9:16 流媒体风聆听回顾，可保存到相册或分享"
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
                Text(text = "保存到相册")
            }
            OutlinedButton(
                onClick = onShare,
                enabled = !exporting,
                modifier = Modifier.weight(1f)
            ) {
                Text(text = "分享")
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
                    text = "正在生成海报…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}
