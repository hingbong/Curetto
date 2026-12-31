package app.curetto.player.feature.library.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.curetto.player.feature.library.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val MIN_THUMB_HEIGHT = 48.dp
private const val MAX_THUMB_FRACTION = 0.4f
private val THUMB_WIDTH_IDLE = 5.dp
private val THUMB_WIDTH_SCROLLING = 6.dp
private val THUMB_WIDTH_DRAGGING = 8.dp
private val THUMB_HIT_WIDTH = 28.dp
internal val FAST_SCROLLBAR_TOUCH_GUTTER = 32.dp
private val BUBBLE_MIN_WIDTH = 48.dp
private val BUBBLE_MAX_WIDTH = 180.dp
private val BUBBLE_GAP = 10.dp
private val DEFAULT_BUBBLE_HALF_HEIGHT = 22.dp
private val OVERLAY_WIDTH = BUBBLE_MAX_WIDTH + BUBBLE_GAP + THUMB_WIDTH_DRAGGING
private const val SCROLL_LINGER_MS = 900L
private const val END_SNAP_FRACTION = 0.995f
private val INTERIOR_SCROLL_RANGE = (1f - END_SNAP_FRACTION)..END_SNAP_FRACTION
private const val FALLBACK_HAPTIC_BUCKETS = 20

private val YEAR_MONTH_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM", Locale.ROOT)

internal data class FastScrollMetrics(
    val totalItems: Int,
    val maxScrollUnits: Float,
    val avgStepPx: Float,
    val scrollFraction: Float,
    val viewportFraction: Float,
    val canScroll: Boolean,
    val itemsPerRow: Int = 1
)

internal data class FastScrollTarget(val itemIndex: Int, val scrollOffsetPx: Int)

internal fun computeListScrollMetrics(
    totalItems: Int,
    visibleIndicesAndSizes: List<Triple<Int, Int, Int>>,
    viewportHeightPx: Int,
    itemSpacingPx: Int,
    canScrollBackward: Boolean,
    canScrollForward: Boolean
): FastScrollMetrics = computeScrollMetricsForUnits(
    totalItems = totalItems,
    totalUnits = totalItems,
    visibleUnitsAndSizes = visibleIndicesAndSizes,
    viewportHeightPx = viewportHeightPx,
    spacingPx = itemSpacingPx,
    canScrollBackward = canScrollBackward,
    canScrollForward = canScrollForward,
    itemsPerRow = 1
)

internal fun computeGridScrollMetrics(
    totalItems: Int,
    visibleRowsAndSizes: List<Triple<Int, Int, Int>>,
    columns: Int,
    viewportHeightPx: Int,
    rowSpacingPx: Int,
    canScrollBackward: Boolean,
    canScrollForward: Boolean
): FastScrollMetrics {
    val safeColumns = columns.coerceAtLeast(1)
    val totalRows = if (totalItems <= 0) 0 else (totalItems + safeColumns - 1) / safeColumns
    return computeScrollMetricsForUnits(
        totalItems = totalItems,
        totalUnits = totalRows,
        visibleUnitsAndSizes = visibleRowsAndSizes,
        viewportHeightPx = viewportHeightPx,
        spacingPx = rowSpacingPx,
        canScrollBackward = canScrollBackward,
        canScrollForward = canScrollForward,
        itemsPerRow = safeColumns
    )
}

private fun computeScrollMetricsForUnits(
    totalItems: Int,
    totalUnits: Int,
    visibleUnitsAndSizes: List<Triple<Int, Int, Int>>,
    viewportHeightPx: Int,
    spacingPx: Int,
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
    itemsPerRow: Int
): FastScrollMetrics {
    val canScroll = canScrollBackward || canScrollForward
    val safeItems = totalItems.coerceAtLeast(0)
    if (safeItems == 0 || totalUnits <= 0 || viewportHeightPx <= 0 ||
        visibleUnitsAndSizes.isEmpty() || !canScroll
    ) {
        return FastScrollMetrics(
            totalItems = safeItems,
            maxScrollUnits = 0f,
            avgStepPx = 0f,
            scrollFraction = 0f,
            viewportFraction = if (safeItems > 0 && viewportHeightPx > 0) 1f else 0f,
            canScroll = false,
            itemsPerRow = itemsPerRow
        )
    }

    val safeSpacing = spacingPx.coerceAtLeast(0)
    var sizeSum = 0L
    for (entry in visibleUnitsAndSizes) {
        sizeSum += entry.third.coerceAtLeast(0)
    }
    val avgSizePx = sizeSum.toFloat() / visibleUnitsAndSizes.size
    val avgStepPx = avgSizePx + safeSpacing
    if (avgStepPx <= 0f) {
        return FastScrollMetrics(
            totalItems = safeItems,
            maxScrollUnits = 0f,
            avgStepPx = 0f,
            scrollFraction = if (canScrollBackward && !canScrollForward) 1f else 0f,
            viewportFraction = 1f,
            canScroll = false,
            itemsPerRow = itemsPerRow
        )
    }

    val viewportUnits = viewportHeightPx.toFloat() / avgStepPx
    val totalUnitsFloat = totalUnits.toFloat()
    val maxScrollUnits = (totalUnitsFloat - viewportUnits).coerceAtLeast(0f)
    val viewportFraction = (viewportUnits / totalUnitsFloat).coerceIn(0f, 1f)
    val firstVisible = visibleUnitsAndSizes.minByOrNull { it.first }!!
    val scrolledIntoFirst = (-firstVisible.second).toFloat() / avgStepPx
    val rawScrollUnits = firstVisible.first.toFloat() + scrolledIntoFirst
    val scrollFraction = when {
        !canScrollBackward -> 0f
        !canScrollForward -> 1f
        // Reserve the endpoints for real scroll boundaries, even with uneven rows.
        maxScrollUnits > 0f -> (rawScrollUnits / maxScrollUnits).coerceIn(INTERIOR_SCROLL_RANGE)
        else -> (firstVisible.first.toFloat() / (totalUnits - 1).coerceAtLeast(1))
            .coerceIn(INTERIOR_SCROLL_RANGE)
    }

    return FastScrollMetrics(
        totalItems = safeItems,
        maxScrollUnits = maxScrollUnits,
        avgStepPx = avgStepPx,
        scrollFraction = scrollFraction,
        viewportFraction = viewportFraction,
        canScroll = true,
        itemsPerRow = itemsPerRow
    )
}

internal fun computeScrollTarget(fraction: Float, metrics: FastScrollMetrics): FastScrollTarget {
    if (metrics.totalItems <= 0) {
        return FastScrollTarget(itemIndex = 0, scrollOffsetPx = 0)
    }
    val clamped = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
    val lastItemIndex = (metrics.totalItems - 1).coerceAtLeast(0)
    if (clamped >= END_SNAP_FRACTION) {
        return FastScrollTarget(itemIndex = lastItemIndex, scrollOffsetPx = 0)
    }
    val targetFloat = clamped * metrics.maxScrollUnits
    val unitIndex = targetFloat.toInt().coerceAtLeast(0)
    val itemIndex = (unitIndex * metrics.itemsPerRow).coerceIn(0, lastItemIndex)
    val offsetPx = ((targetFloat - unitIndex) * metrics.avgStepPx).roundToInt().coerceAtLeast(0)
    return FastScrollTarget(itemIndex = itemIndex, scrollOffsetPx = offsetPx)
}

internal fun fastScrollAdjustment(
    value: Float,
    metrics: FastScrollMetrics,
    isDragging: Boolean
): FastScrollTarget? {
    if (isDragging || !metrics.canScroll || metrics.totalItems <= 0 || !value.isFinite()) {
        return null
    }
    val fraction = value.coerceIn(0f, 1f)
    if (fraction == metrics.scrollFraction) return null
    return computeScrollTarget(fraction, metrics)
}

internal fun formatYearMonth(epochMs: Long): String = Instant.ofEpochMilli(epochMs)
    .atZone(ZoneId.systemDefault())
    .format(YEAR_MONTH_FORMATTER)

@Composable
internal fun DraggableFastScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    labelForIndex: ((Int) -> String?)? = null
) {
    val metricsState = remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val viewportHeightPx = (
                info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding
                ).takeIf { it > 0 } ?: info.viewportSize.height
            computeListScrollMetrics(
                totalItems = info.totalItemsCount,
                visibleIndicesAndSizes = info.visibleItemsInfo.map { item ->
                    Triple(item.index, item.offset, item.size)
                },
                viewportHeightPx = viewportHeightPx,
                itemSpacingPx = info.mainAxisItemSpacing,
                canScrollBackward = listState.canScrollBackward,
                canScrollForward = listState.canScrollForward
            )
        }
    }
    DraggableFastScrollbarCore(
        metricsState = metricsState,
        isScrollInProgress = listState.isScrollInProgress,
        scrollKey = listState,
        onScrollTo = { target ->
            listState.scrollToItem(target.itemIndex, target.scrollOffsetPx)
        },
        modifier = modifier,
        labelForIndex = labelForIndex
    )
}

internal fun inferGridColumnCount(
    visibleItems: List<Triple<Int, Int, Int>>,
    maxVisibleRowSize: Int
): Int {
    var inferred = maxVisibleRowSize.coerceAtLeast(1)
    for ((index, row, column) in visibleItems) {
        if (row > 0 && column >= 0 && index >= column) {
            val candidate = (index - column) / row
            if (candidate > inferred) inferred = candidate
        }
    }
    return inferred
}

@Composable
internal fun DraggableFastScrollbar(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    labelForIndex: ((Int) -> String?)? = null
) {
    val metricsState = remember(gridState) {
        derivedStateOf {
            val info = gridState.layoutInfo
            val viewportHeightPx = (
                info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding
                ).takeIf { it > 0 } ?: info.viewportSize.height
            val groupedByRow = info.visibleItemsInfo
                .filter { it.row != LazyGridItemInfo.UnknownRow }
                .groupBy { it.row }
            val maxRowSize = groupedByRow.maxOfOrNull { it.value.size } ?: 1
            val visiblePositions = info.visibleItemsInfo
                .filter {
                    it.row != LazyGridItemInfo.UnknownRow &&
                        it.column != LazyGridItemInfo.UnknownColumn
                }
                .map { Triple(it.index, it.row, it.column) }
            val columns = inferGridColumnCount(visiblePositions, maxRowSize)
            val visibleRows = groupedByRow.entries
                .sortedBy { it.key }
                .map { (row, items) ->
                    Triple(
                        row,
                        items.minOf { it.offset.y },
                        items.maxOf { it.size.height }
                    )
                }
            computeGridScrollMetrics(
                totalItems = info.totalItemsCount,
                visibleRowsAndSizes = visibleRows,
                columns = columns,
                viewportHeightPx = viewportHeightPx,
                rowSpacingPx = info.mainAxisItemSpacing,
                canScrollBackward = gridState.canScrollBackward,
                canScrollForward = gridState.canScrollForward
            )
        }
    }
    DraggableFastScrollbarCore(
        metricsState = metricsState,
        isScrollInProgress = gridState.isScrollInProgress,
        scrollKey = gridState,
        onScrollTo = { target ->
            gridState.scrollToItem(target.itemIndex, target.scrollOffsetPx)
        },
        modifier = modifier,
        labelForIndex = labelForIndex
    )
}

@Composable
internal fun DraggableFastScrollbarCore(
    metricsState: State<FastScrollMetrics>,
    isScrollInProgress: Boolean,
    scrollKey: Any,
    onScrollTo: suspend (FastScrollTarget) -> Unit,
    modifier: Modifier = Modifier,
    labelForIndex: ((Int) -> String?)? = null
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var trackHeightPx by remember { mutableIntStateOf(0) }
    var bubbleHeightPx by remember { mutableIntStateOf(0) }
    var isDragging by remember(scrollKey) { mutableStateOf(false) }
    var dragFraction by remember(scrollKey) { mutableStateOf<Float?>(null) }
    var dragAnchorTopPx by remember(scrollKey) { mutableFloatStateOf(0f) }
    var dragTargetIndex by remember(scrollKey) { mutableIntStateOf(-1) }
    var lastHapticKey by remember(scrollKey) { mutableStateOf<String?>(null) }
    var scrollJob by remember(scrollKey) { mutableStateOf<Job?>(null) }
    var showActiveState by remember(scrollKey) { mutableStateOf(false) }
    val canScroll by remember(metricsState) {
        derivedStateOf { metricsState.value.canScroll }
    }

    if (!canScroll && !isDragging) return

    LaunchedEffect(isScrollInProgress, isDragging) {
        if (isScrollInProgress || isDragging) {
            showActiveState = true
        } else {
            delay(SCROLL_LINGER_MS)
            showActiveState = false
        }
    }

    val thumbWidth by animateDpAsState(
        targetValue = when {
            isDragging -> THUMB_WIDTH_DRAGGING
            showActiveState -> THUMB_WIDTH_SCROLLING
            else -> THUMB_WIDTH_IDLE
        },
        label = "fastScrollThumbWidth"
    )
    val thumbAlpha by animateFloatAsState(
        targetValue = when {
            isDragging -> 1f
            showActiveState -> 0.75f
            else -> 0.45f
        },
        label = "fastScrollThumbAlpha"
    )
    val thumbColor = if (isDragging) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    val minThumbHeightPx = with(density) { MIN_THUMB_HEIGHT.toPx() }
    val thumbDraggingWidthPx = with(density) { THUMB_WIDTH_DRAGGING.roundToPx() }
    val bubbleGapPx = with(density) { BUBBLE_GAP.roundToPx() }
    val defaultBubbleHalfPx = with(density) { DEFAULT_BUBBLE_HALF_HEIGHT.toPx() }
    val thumbHeightPx by remember(metricsState, minThumbHeightPx) {
        derivedStateOf {
            val height = trackHeightPx.toFloat()
            if (height <= 0f) return@derivedStateOf 0
            val safeMin = minThumbHeightPx.coerceAtMost(height)
            val maxThumb = (height * MAX_THUMB_FRACTION).coerceIn(safeMin, height)
            (height * metricsState.value.viewportFraction)
                .coerceIn(safeMin, maxThumb)
                .roundToInt()
        }
    }
    val safeMinThumbHeightPx = minThumbHeightPx.coerceAtMost(trackHeightPx.toFloat())
    val maxThumbTopPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(0).toFloat()
    val thumbHeightDp = with(density) { thumbHeightPx.toDp() }
    val hitBoxHeightDp = with(density) {
        thumbHeightPx.toFloat().coerceAtLeast(safeMinThumbHeightPx).toDp()
    }

    val currentMetricsState by rememberUpdatedState(metricsState)
    val currentTrackHeightPx by rememberUpdatedState(trackHeightPx)
    val currentMaxThumbTopPx by rememberUpdatedState(maxThumbTopPx)
    val currentOnScrollTo by rememberUpdatedState(onScrollTo)
    val currentLabelForIndex by rememberUpdatedState(labelForIndex)
    val scrollbarDescription = stringResource(R.string.fast_scrollbar_description)

    val computeRestingThumbTopPx: () -> Int = {
        val fraction = currentMetricsState.value.scrollFraction.coerceIn(0f, 1f)
        (fraction * currentMaxThumbTopPx).roundToInt()
    }
    val computeActiveThumbTopPx: () -> Int = {
        val fraction = (dragFraction ?: currentMetricsState.value.scrollFraction).coerceIn(0f, 1f)
        (fraction * currentMaxThumbTopPx).roundToInt()
    }
    val computeHitBoxTopPx: () -> Int = {
        if (isDragging) dragAnchorTopPx.roundToInt() else computeRestingThumbTopPx()
    }

    Box(
        modifier = modifier
            .width(OVERLAY_WIDTH)
            .onSizeChanged { layoutSize -> trackHeightPx = layoutSize.height }
    ) {
        val bubbleLabel = if (isDragging && dragTargetIndex >= 0 && labelForIndex != null) {
            labelForIndex(dragTargetIndex)?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        if (bubbleLabel != null && trackHeightPx > 0) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset {
                        val thumbCenterY = computeActiveThumbTopPx() + thumbHeightPx / 2f
                        val halfBubbleHeight = if (bubbleHeightPx > 0) {
                            bubbleHeightPx / 2f
                        } else {
                            defaultBubbleHalfPx
                        }
                        val bubbleTopPx = (thumbCenterY - halfBubbleHeight)
                            .roundToInt()
                            .coerceIn(0, (trackHeightPx - bubbleHeightPx).coerceAtLeast(0))
                        IntOffset(
                            x = -(thumbDraggingWidthPx + bubbleGapPx),
                            y = bubbleTopPx
                        )
                    }
                    .widthIn(min = BUBBLE_MIN_WIDTH, max = BUBBLE_MAX_WIDTH)
                    .onSizeChanged { layoutSize -> bubbleHeightPx = layoutSize.height },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp
            ) {
                Text(
                    text = bubbleLabel,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }
        if (trackHeightPx > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(x = 0, y = computeActiveThumbTopPx()) }
                    .width(thumbWidth)
                    .height(thumbHeightDp)
                    .graphicsLayer { alpha = thumbAlpha }
                    .background(color = thumbColor, shape = RoundedCornerShape(percent = 50))
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(x = 0, y = computeHitBoxTopPx()) }
                    .width(THUMB_HIT_WIDTH)
                    .height(hitBoxHeightDp)
                    .testTag("fast_scroll_thumb")
                    .semantics {
                        contentDescription = scrollbarDescription
                        progressBarRangeInfo = ProgressBarRangeInfo(
                            current = dragFraction ?: currentMetricsState.value.scrollFraction,
                            range = 0f..1f,
                            steps = 0
                        )
                        setProgress { value ->
                            val target = fastScrollAdjustment(
                                value,
                                currentMetricsState.value,
                                isDragging
                            ) ?: return@setProgress false
                            scrollJob?.cancel()
                            scrollJob = scope.launch { currentOnScrollTo(target) }
                            true
                        }
                    }
                    .pointerInput(scrollKey) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (currentTrackHeightPx <= 0) return@awaitEachGesture
                            down.consume()
                            scrollJob?.cancel()
                            val anchorTopPx = computeRestingThumbTopPx().toFloat()
                            val grabOffsetY = down.position.y
                            val initialMetrics = currentMetricsState.value
                            val initialFraction = initialMetrics.scrollFraction.coerceIn(0f, 1f)
                            val initialTarget = computeScrollTarget(initialFraction, initialMetrics)
                            dragAnchorTopPx = anchorTopPx
                            dragFraction = initialFraction
                            dragTargetIndex = initialTarget.itemIndex
                            lastHapticKey = computeHapticKey(
                                targetIndex = initialTarget.itemIndex,
                                totalItems = initialMetrics.totalItems,
                                labelForIndex = currentLabelForIndex
                            )
                            isDragging = true
                            try {
                                drag(down.id) { change ->
                                    change.consume()
                                    val liveMetrics = currentMetricsState.value
                                    val liveMaxThumbTopPx = currentMaxThumbTopPx
                                    val fingerYInTrack = anchorTopPx + change.position.y
                                    val newThumbTop = (fingerYInTrack - grabOffsetY)
                                        .coerceIn(0f, liveMaxThumbTopPx)
                                    val fraction = if (liveMaxThumbTopPx > 0f) {
                                        newThumbTop / liveMaxThumbTopPx
                                    } else {
                                        0f
                                    }
                                    val target = computeScrollTarget(fraction, liveMetrics)
                                    dragFraction = fraction
                                    dragTargetIndex = target.itemIndex
                                    val hapticKey = computeHapticKey(
                                        targetIndex = target.itemIndex,
                                        totalItems = liveMetrics.totalItems,
                                        labelForIndex = currentLabelForIndex
                                    )
                                    if (hapticKey != null && hapticKey != lastHapticKey) {
                                        lastHapticKey = hapticKey
                                        haptics.performHapticFeedback(
                                            HapticFeedbackType.TextHandleMove
                                        )
                                    }
                                    scrollJob?.cancel()
                                    scrollJob = scope.launch {
                                        currentOnScrollTo(target)
                                    }
                                }
                            } finally {
                                isDragging = false
                                dragFraction = null
                                dragTargetIndex = -1
                                lastHapticKey = null
                            }
                        }
                    }
            )
        }
    }
}

private fun computeHapticKey(
    targetIndex: Int,
    totalItems: Int,
    labelForIndex: ((Int) -> String?)?
): String? {
    if (labelForIndex != null) {
        return labelForIndex(targetIndex)?.takeIf { it.isNotBlank() }
    }
    if (totalItems <= 0) return null
    val bucketSize = (totalItems / FALLBACK_HAPTIC_BUCKETS).coerceAtLeast(1)
    return (targetIndex / bucketSize).toString()
}
