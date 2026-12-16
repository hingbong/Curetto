package app.curetto.player.feature.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.AudioArtwork
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.designsystem.theme.rememberArtworkColorScheme
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.RankedArtistStat
import app.curetto.player.core.model.RankedTrackStat
import app.curetto.player.core.model.RecapReport

private data class PosterCover(val contentUri: String, val albumKey: String)

private val POSTER_BASE_COLOR = Color(0xFF0A0612)

/**
 * 9:16 streaming-style listening recap poster. The gradient background is derived from the top
 * album/track cover through [rememberArtworkColorScheme], with the top covers arranged as a
 * collage above compact Top 3 track/artist rankings and Curetto branding.
 */
@Composable
fun RecapPoster(report: RecapReport, periodLabel: String, modifier: Modifier = Modifier) {
    val covers = remember(report) { posterCovers(report) }
    val seedArtwork = covers.firstOrNull()?.let { cover ->
        AudioArtwork(contentUri = cover.contentUri, albumKey = cover.albumKey)
    }
    val colorScheme = rememberArtworkColorScheme(
        artwork = seedArtwork,
        colorMode = ArtworkColorMode.VIBRANT_FIRST
    )
    val background = remember(colorScheme.primary, colorScheme.tertiary) {
        Brush.verticalGradient(
            colors = listOf(
                lerp(POSTER_BASE_COLOR, colorScheme.primary, 0.62f),
                lerp(POSTER_BASE_COLOR, colorScheme.tertiary, 0.42f),
                POSTER_BASE_COLOR
            )
        )
    }
    val topGlow = remember(colorScheme.tertiary) {
        Brush.radialGradient(
            colors = listOf(colorScheme.tertiary.copy(alpha = 0.55f), Color.Transparent)
        )
    }
    val bottomGlow = remember(colorScheme.primary) {
        Brush.radialGradient(
            colors = listOf(colorScheme.primary.copy(alpha = 0.45f), Color.Transparent)
        )
    }
    val density = LocalDensity.current

    Box(
        modifier = modifier
            .widthIn(max = 300.dp)
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(24.dp))
            .background(background)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 56.dp, y = (-48).dp)
                .size(200.dp)
                .background(topGlow)
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = (-56).dp, y = 48.dp)
                .size(220.dp)
                .background(bottomGlow)
        )
        CompositionLocalProvider(
            LocalDensity provides Density(density = density.density, fontScale = 1f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                PosterHeader(periodLabel = periodLabel)
                PosterHero(report = report)
                PosterCollage(covers = covers)
                PosterRankings(report = report)
                PosterFooter()
            }
        }
    }
}

private fun posterCovers(report: RecapReport): List<PosterCover> {
    val albumCovers = report.topAlbums.mapNotNull { album ->
        val uri = album.artworkUri?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        PosterCover(contentUri = uri, albumKey = album.albumKey)
    }
    val trackCovers = report.topTracks.mapNotNull { stat ->
        val track = stat.resolvedTrack ?: return@mapNotNull null
        val uri = track.contentUri.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        PosterCover(contentUri = uri, albumKey = track.albumKey)
    }
    return (albumCovers + trackCovers)
        .distinctBy { cover -> "${cover.albumKey}|${cover.contentUri}" }
        .take(3)
}

@Composable
private fun PosterHeader(periodLabel: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.poster_brand),
            color = Color.White,
            fontSize = 20.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.5.sp
        )
        Spacer(modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .widthIn(max = 170.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.18f))
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                text = periodLabel,
                color = Color.White,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PosterHero(report: RecapReport) {
    val peakHour = if (report.peakHourRangeLabel.isBlank()) {
        stringResource(R.string.empty_value)
    } else {
        report.peakHourRangeLabel
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(R.string.poster_recap_title),
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 9.sp,
            lineHeight = 11.sp,
            letterSpacing = 1.5.sp
        )
        Text(
            text = formatDurationMs(report.totalListenedMs),
            color = Color.White,
            fontSize = 36.sp,
            lineHeight = 40.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = stringResource(
                R.string.poster_valid_plays_hires,
                report.totalValidPlays,
                formatHiResRatio(report.hiResPlayRatio)
            ),
            color = Color.White.copy(alpha = 0.78f),
            fontSize = 10.sp,
            lineHeight = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = stringResource(R.string.poster_peak_hour, peakHour),
            color = Color.White.copy(alpha = 0.62f),
            fontSize = 9.sp,
            lineHeight = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PosterCollage(covers: List<PosterCover>) {
    if (covers.isEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.poster_brand),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PosterCoverTile(
            cover = covers.getOrNull(0),
            tileSize = 120.dp,
            corner = 18.dp
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PosterCoverTile(cover = covers.getOrNull(1), tileSize = 56.dp, corner = 12.dp)
            PosterCoverTile(cover = covers.getOrNull(2), tileSize = 56.dp, corner = 12.dp)
        }
    }
}

@Composable
private fun PosterCoverTile(cover: PosterCover?, tileSize: Dp, corner: Dp) {
    CurettoArtwork(
        contentUri = cover?.contentUri,
        albumKey = cover?.albumKey.orEmpty(),
        contentDescription = null,
        modifier = Modifier.size(tileSize),
        shape = RoundedCornerShape(corner)
    )
}

@Composable
private fun PosterRankings(report: RecapReport) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (report.topTracks.isNotEmpty()) {
            PosterSectionLabel(text = stringResource(R.string.poster_section_top_tracks))
            report.topTracks.take(3).forEachIndexed { index, stat ->
                PosterTrackRow(rank = index + 1, stat = stat)
            }
        }
        if (report.topArtists.isNotEmpty()) {
            PosterSectionLabel(text = stringResource(R.string.poster_section_top_artists))
            report.topArtists.take(3).forEachIndexed { index, stat ->
                PosterArtistRow(rank = index + 1, stat = stat)
            }
        }
        if (report.topTracks.isEmpty() && report.topArtists.isEmpty()) {
            Text(
                text = stringResource(R.string.poster_empty_rankings),
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 10.sp,
                lineHeight = 13.sp
            )
        }
    }
}

@Composable
private fun PosterSectionLabel(text: String) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.55f),
        fontSize = 8.sp,
        lineHeight = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.sp
    )
}

@Composable
private fun PosterTrackRow(rank: Int, stat: RankedTrackStat) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = rank.toString(),
            modifier = Modifier.width(16.dp),
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 9.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.Bold
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = localizedTrackTitle(stat.title),
                color = Color.White,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = localizedArtistName(stat.artistDisplay),
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 8.sp,
                lineHeight = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.plays_count, stat.validPlayCount),
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 8.sp,
            lineHeight = 10.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun PosterArtistRow(rank: Int, stat: RankedArtistStat) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = rank.toString(),
            modifier = Modifier.width(16.dp),
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 9.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = localizedArtistName(stat.artistName),
            modifier = Modifier.weight(1f),
            color = Color.White,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.plays_count, stat.validPlayCount),
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 8.sp,
            lineHeight = 10.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun PosterFooter() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.poster_brand),
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 8.sp,
            lineHeight = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = stringResource(R.string.poster_footer),
            color = Color.White.copy(alpha = 0.45f),
            fontSize = 8.sp,
            lineHeight = 10.sp
        )
    }
}
