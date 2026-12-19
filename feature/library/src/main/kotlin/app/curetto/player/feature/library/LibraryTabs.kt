package app.curetto.player.feature.library

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSortField

internal fun GridDensity.gridCellMinSize(): Dp = when (this) {
    GridDensity.COMPACT -> 100.dp
    GridDensity.STANDARD -> 156.dp
    GridDensity.RELAXED -> 220.dp
}

internal data class LibraryGridMetrics(
    val contentPadding: PaddingValues,
    val spacing: Dp,
    val cardPadding: PaddingValues,
    val artistCardPadding: PaddingValues
)

internal fun GridDensity.gridMetrics(bottomPadding: Dp): LibraryGridMetrics = when (this) {
    GridDensity.COMPACT -> LibraryGridMetrics(
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = 8.dp,
            bottom = bottomPadding
        ),
        spacing = 8.dp,
        cardPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        artistCardPadding = PaddingValues(8.dp)
    )
    GridDensity.STANDARD, GridDensity.RELAXED -> LibraryGridMetrics(
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 8.dp,
            bottom = bottomPadding
        ),
        spacing = 12.dp,
        cardPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        artistCardPadding = PaddingValues(12.dp)
    )
}

@Composable
internal fun EmptyTabMessage(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/** Section label for a track sort key (A-Z, kana, kanji for unresolved kanji, or #). */
internal fun sectionKeyFor(sortKey: String?): String = JapaneseSorting.sectionKey(sortKey)

@StringRes
internal fun trackSortLabelRes(field: TrackSortField): Int = when (field) {
    TrackSortField.TITLE -> R.string.sort_field_title
    TrackSortField.ARTIST -> R.string.sort_field_artist
    TrackSortField.ALBUM -> R.string.sort_field_album
    TrackSortField.DATE_ADDED -> R.string.sort_field_date_added
    TrackSortField.DURATION -> R.string.sort_field_duration
}

@StringRes
internal fun albumSortLabelRes(field: AlbumSortField): Int = when (field) {
    AlbumSortField.TITLE -> R.string.sort_field_title
    AlbumSortField.ARTIST -> R.string.sort_field_artist
    AlbumSortField.YEAR -> R.string.sort_field_year
    AlbumSortField.TRACK_COUNT -> R.string.sort_field_track_count
}

@StringRes
internal fun artistSortLabelRes(field: ArtistSortField): Int = when (field) {
    ArtistSortField.NAME -> R.string.sort_field_name
    ArtistSortField.TRACK_COUNT -> R.string.sort_field_track_count
    ArtistSortField.ALBUM_COUNT -> R.string.sort_field_album_count
}

@StringRes
internal fun playlistSortLabelRes(field: PlaylistSortField): Int = when (field) {
    PlaylistSortField.NAME -> R.string.sort_field_name
    PlaylistSortField.UPDATED_AT -> R.string.sort_field_updated_at
    PlaylistSortField.TRACK_COUNT -> R.string.sort_field_track_count
}

@Composable
internal fun <T> SortSelectorChip(
    field: T,
    direction: SortDirection,
    options: List<T>,
    labelFor: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val directionLabel = stringResource(
        if (direction == SortDirection.ASCENDING) {
            R.string.sort_ascending
        } else {
            R.string.sort_descending
        }
    )
    val directionIconRes = if (direction == SortDirection.ASCENDING) {
        DesignR.drawable.ic_arrow_upward
    } else {
        DesignR.drawable.ic_arrow_downward
    }
    Box(modifier = modifier) {
        FilterChip(
            selected = true,
            onClick = { expanded = true },
            modifier = Modifier.testTag("library_sort_chip"),
            label = {
                Text(
                    text = labelFor(field),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_sort),
                    contentDescription = stringResource(R.string.sort_by)
                )
            },
            trailingIcon = {
                Icon(
                    painter = painterResource(directionIconRes),
                    contentDescription = directionLabel
                )
            }
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { option ->
                val selected = option == field
                DropdownMenuItem(
                    text = {
                        Text(
                            text = labelFor(option),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                painter = painterResource(directionIconRes),
                                contentDescription = directionLabel,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        null
                    }
                )
            }
        }
    }
}

@Composable
internal fun SongsActionButton(
    text: String,
    @DrawableRes iconRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minWidth = 1.dp, minHeight = 36.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = text, maxLines = 1)
    }
}

/**
 * Fades the viewport edges of a horizontally scrollable row while it can scroll in that direction.
 * Apply this before the scroll modifier so the fades stay pinned to the viewport, not the content.
 */
internal fun Modifier.horizontalFadeEdge(scrollState: ScrollState): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithContent {
            drawContent()
            val leftFadeWidth = 12.dp.toPx()
            val rightFadeWidth = 16.dp.toPx()
            if (scrollState.canScrollBackward) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.Black),
                        startX = 0f,
                        endX = leftFadeWidth
                    ),
                    size = Size(leftFadeWidth, size.height),
                    blendMode = BlendMode.DstIn
                )
            }
            if (scrollState.canScrollForward) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Black, Color.Transparent),
                        startX = size.width - rightFadeWidth,
                        endX = size.width
                    ),
                    topLeft = Offset(size.width - rightFadeWidth, 0f),
                    size = Size(rightFadeWidth, size.height),
                    blendMode = BlendMode.DstIn
                )
            }
        }
