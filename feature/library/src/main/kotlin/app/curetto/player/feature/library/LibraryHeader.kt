package app.curetto.player.feature.library

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSortField
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Coordinates the shared collapsible header (search bar, tab chips, and active tab action row)
 * across all library tabs in both portrait and landscape orientations.
 */
internal class CollapsibleHeaderState(
    private val scope: CoroutineScope,
    private val isCollapseEnabled: () -> Boolean,
    private val canCollapse: () -> Boolean
) {
    /** Measured natural height of the collapsible region in px (non-snapshot to avoid loops). */
    private var heightPx: Float = 0f

    /** Vertical offset in [-heightPx, 0]. Read only in layout scope for relayout-only scroll. */
    var offsetPx: Float by mutableFloatStateOf(0f)
        private set

    private var snapJob: Job? = null

    fun updateMeasuredHeight(measuredHeightPx: Float) {
        heightPx = measuredHeightPx
        val clamped = offsetPx.coerceIn(-measuredHeightPx, 0f)
        if (clamped != offsetPx) {
            offsetPx = clamped
        }
    }

    fun expand(animate: Boolean = true) {
        snapJob?.cancel()
        if (!animate || offsetPx == 0f) {
            offsetPx = 0f
            return
        }
        snapJob = scope.launch { animateTo(0f) }
    }

    private suspend fun animateTo(target: Float) {
        val maxHeight = heightPx
        val start = if (maxHeight > 0f) offsetPx.coerceIn(-maxHeight, 0f) else 0f
        val clampedTarget = if (maxHeight > 0f) target.coerceIn(-maxHeight, 0f) else 0f
        offsetPx = start
        Animatable(start).animateTo(
            targetValue = clampedTarget,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
        ) {
            offsetPx = if (heightPx > 0f) value.coerceIn(-heightPx, 0f) else 0f
        }
    }

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val delta = available.y
            val maxHeight = heightPx
            if (maxHeight <= 0f || delta == 0f) return Offset.Zero

            if (source == NestedScrollSource.UserInput) {
                snapJob?.cancel()
            }

            val current = offsetPx.coerceIn(-maxHeight, 0f)
            if (current != offsetPx) {
                offsetPx = current
            }

            return if (delta < 0f) {
                if (!isCollapseEnabled() || (!canCollapse() && current >= 0f)) {
                    Offset.Zero
                } else {
                    val newOffset = (current + delta).coerceIn(-maxHeight, 0f)
                    val consumed = newOffset - current
                    offsetPx = newOffset
                    Offset(0f, consumed)
                }
            } else {
                if (current >= 0f) {
                    Offset.Zero
                } else {
                    val newOffset = (current + delta).coerceIn(-maxHeight, 0f)
                    val consumed = newOffset - current
                    offsetPx = newOffset
                    Offset(0f, consumed)
                }
            }
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            val maxHeight = heightPx
            if (maxHeight <= 0f) return Velocity.Zero
            val current = offsetPx.coerceIn(-maxHeight, 0f)
            if (current != offsetPx) {
                offsetPx = current
            }
            if (current == 0f || current == -maxHeight) return Velocity.Zero

            val target = when {
                !isCollapseEnabled() -> 0f
                available.y < -200f -> -maxHeight
                available.y > 200f -> 0f
                current < -maxHeight * 0.5f -> -maxHeight
                else -> 0f
            }
            snapJob?.cancel()
            snapJob = scope.launch { animateTo(target) }
            return Velocity.Zero
        }
    }
}

@Composable
internal fun rememberCollapsibleHeaderState(
    isCollapseEnabled: () -> Boolean,
    canCollapse: () -> Boolean
): CollapsibleHeaderState {
    val scope = rememberCoroutineScope()
    val currentIsCollapseEnabled by rememberUpdatedState(isCollapseEnabled)
    val currentCanCollapse by rememberUpdatedState(canCollapse)
    return remember(scope) {
        CollapsibleHeaderState(
            scope = scope,
            isCollapseEnabled = { currentIsCollapseEnabled() },
            canCollapse = { currentCanCollapse() }
        )
    }
}

@Composable
internal fun LibraryPinnedHeader(
    showLocateButton: Boolean,
    onLocateClick: () -> Unit,
    compactHeight: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = if (compactHeight) 4.dp else 10.dp,
                bottom = if (compactHeight) 2.dp else 4.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.library_title),
            style = if (compactHeight) {
                MaterialTheme.typography.titleLarge
            } else {
                MaterialTheme.typography.headlineMedium
            },
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f)
        )
        if (showLocateButton) {
            FilledTonalButton(
                onClick = onLocateClick,
                modifier = Modifier.testTag("library_locate_button"),
                contentPadding = PaddingValues(
                    horizontal = 12.dp,
                    vertical = if (compactHeight) 4.dp else 6.dp
                )
            ) {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_my_location_rounded),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.library_locate_current_playing),
                    maxLines = 1,
                    modifier = Modifier.padding(start = 6.dp)
                )
            }
        }
    }
}

@Composable
internal fun LibrarySearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    compactHeight: Boolean,
    modifier: Modifier = Modifier,
    atLibraryRoot: Boolean = false
) {
    val focusManager = LocalFocusManager.current
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(24.dp)
    val fieldHeight = if (compactHeight) 40.dp else 46.dp
    val colors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
    )
    val searchState = rememberTextFieldState(query)
    val currentOnQueryChange by rememberUpdatedState(onQueryChange)
    LaunchedEffect(searchState) {
        snapshotFlow { searchState.text.toString() }.collect { currentOnQueryChange(it) }
    }
    // Mirror a reset from locating the playing track without interfering with IME edits.
    LaunchedEffect(query) {
        if (query.isEmpty() && searchState.text.isNotEmpty()) searchState.clearText()
    }
    val hasQuery = searchState.text.isNotEmpty()
    fun clearSearch() {
        searchState.clearText()
        onQueryChange("")
    }
    BackHandler(enabled = atLibraryRoot && hasQuery) {
        clearSearch()
        focusManager.clearFocus()
    }

    BasicTextField(
        state = searchState,
        modifier = modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .heightIn(min = fieldHeight)
            .testTag("library_search_input"),
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = KeyboardActionHandler { focusManager.clearFocus() },
        interactionSource = interactionSource,
        inputTransformation = InputTransformation {
            if (length > MAX_SEARCH_QUERY_LENGTH) {
                val truncated = truncateSearchQuery(asCharSequence().toString())
                replace(0, length, truncated)
            }
        },
        lineLimits = TextFieldLineLimits.SingleLine,
        decorator = OutlinedTextFieldDefaults.decorator(
            state = searchState,
            enabled = true,
            lineLimits = TextFieldLineLimits.SingleLine,
            outputTransformation = null,
            interactionSource = interactionSource,
            placeholder = {
                Text(
                    text = stringResource(R.string.library_search_placeholder),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            },
            leadingIcon = {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_search),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            },
            trailingIcon = if (hasQuery) {
                {
                    IconButton(
                        onClick = ::clearSearch,
                        modifier = Modifier.testTag("library_search_clear_button")
                    ) {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_close),
                            contentDescription = stringResource(R.string.library_clear_search),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            } else {
                null
            },
            colors = colors,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            container = {
                OutlinedTextFieldDefaults.Container(
                    enabled = true,
                    isError = false,
                    interactionSource = interactionSource,
                    colors = colors,
                    shape = shape
                )
            }
        )
    )
}

@Composable
internal fun LibraryTabChips(
    selected: LibraryTab,
    onSelect: (LibraryTab) -> Unit,
    compactHeight: Boolean
) {
    val listState = rememberLazyListState()
    LazyRow(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .horizontalFadeEdge(
                canScrollBackward = { listState.canScrollBackward },
                canScrollForward = { listState.canScrollForward }
            ),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = if (compactHeight) 0.dp else 2.dp,
            bottom = if (compactHeight) 0.dp else 2.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(items = LibraryTab.entries.toList(), key = { it.name }) { tab ->
            FilterChip(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                label = { Text(stringResource(tab.labelRes)) }
            )
        }
    }
}

@Composable
internal fun SongsActionBar(
    sortField: TrackSortField,
    sortDirection: SortDirection,
    onPlayAll: () -> Unit,
    onPlayRandom: () -> Unit,
    onSmartPick: () -> Unit,
    onSortSelect: (TrackSortField) -> Unit,
    compactHeight: Boolean
) {
    val actionsScrollState = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = 0.dp,
                bottom = if (compactHeight) 2.dp else 4.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalFadeEdge(
                    canScrollBackward = { actionsScrollState.canScrollBackward },
                    canScrollForward = { actionsScrollState.canScrollForward }
                )
                .horizontalScroll(actionsScrollState),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SongsActionButton(
                text = stringResource(R.string.play_all),
                iconRes = DesignR.drawable.ic_play_arrow,
                onClick = onPlayAll,
                modifier = Modifier.testTag("songs_play_all_button")
            )
            Spacer(modifier = Modifier.width(2.dp))
            CompactActionIconButton(
                iconRes = DesignR.drawable.ic_shuffle,
                label = stringResource(R.string.play_random),
                onClick = onPlayRandom,
                modifier = Modifier.testTag("songs_play_random_button")
            )
            CompactActionIconButton(
                iconRes = DesignR.drawable.ic_auto_awesome,
                label = stringResource(R.string.songs_play_smart),
                onClick = onSmartPick,
                modifier = Modifier.testTag("songs_smart_pick_button")
            )
        }
        SortSelectorChip(
            field = sortField,
            direction = sortDirection,
            options = TrackSortField.entries,
            labelFor = { field -> stringResource(trackSortLabelRes(field)) },
            onSelect = onSortSelect
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompactActionIconButton(
    @DrawableRes iconRes: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            TooltipAnchorPosition.Above
        ),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState()
    ) {
        FilledTonalIconButton(
            onClick = onClick,
            modifier = modifier
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
internal fun <T> CollectionSortBar(
    field: T,
    direction: SortDirection,
    options: List<T>,
    labelFor: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    compactHeight: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = 0.dp,
                bottom = if (compactHeight) 2.dp else 4.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End
    ) {
        SortSelectorChip(
            field = field,
            direction = direction,
            options = options,
            labelFor = labelFor,
            onSelect = onSelect
        )
    }
}

@Composable
internal fun PlaylistsActionBar(
    sortField: PlaylistSortField,
    sortDirection: SortDirection,
    onSortSelect: (PlaylistSortField) -> Unit,
    onCreateClick: () -> Unit,
    compactHeight: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = 0.dp,
                bottom = if (compactHeight) 2.dp else 4.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        SortSelectorChip(
            field = sortField,
            direction = sortDirection,
            options = PlaylistSortField.entries,
            labelFor = { field -> stringResource(playlistSortLabelRes(field)) },
            onSelect = onSortSelect
        )
        FilledTonalButton(
            onClick = onCreateClick,
            modifier = Modifier.testTag("playlists_create_button"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Icon(
                painter = painterResource(DesignR.drawable.ic_add),
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.playlists_create), maxLines = 1)
        }
    }
}
