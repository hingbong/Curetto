package app.curetto.player.feature.library.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.curetto.player.core.model.JapaneseSortText
import kotlinx.coroutines.launch

private val RAIL_WIDTH = 24.dp
private val BUBBLE_SIZE = 56.dp
private val BUBBLE_GAP = 4.dp
private val SLOT_HEIGHT = 15.dp
private val RAIL_OVERLAY_WIDTH = BUBBLE_SIZE + BUBBLE_GAP + RAIL_WIDTH
internal const val SKIPPED_LABEL = "·"
private const val UNSET_SECTION = -1

/**
 * Draggable fast index rail with a floating section bubble.
 *
 * [sections] holds the section labels in list order and [sectionStarts] maps each label to the
 * LazyColumn item index of its header. When the rail is too short for one row per section the
 * rows are thinned, and every row carries the section it stands for, so pressing a row always
 * jumps to the section that row belongs to. The caller is expected to supply the spacing that
 * keeps the rail clear of the mini player in [modifier].
 */
@Composable
internal fun DraggableFastIndexBar(
    sections: List<String>,
    sectionStarts: Map<String, Int>,
    listState: LazyListState,
    modifier: Modifier = Modifier
) {
    if (sections.isEmpty()) return
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var railHeightPx by remember { mutableIntStateOf(0) }
    // Keyed on [sections] so a shrinking library can never leave a row index pointing past the
    // end of the new rail.
    var activeRow by remember(sections) { mutableStateOf<Int?>(null) }
    var lastScrolledSection by remember(sections) { mutableIntStateOf(-1) }

    val slotHeightPx = with(density) { SLOT_HEIGHT.toPx() }
    val maxSlots = if (railHeightPx <= 0) {
        sections.size
    } else {
        (railHeightPx / slotHeightPx).toInt().coerceAtLeast(1)
    }
    val rows = remember(sections, maxSlots) { indexRailRows(sections, maxSlots) }
    val railWidthPx = with(density) { RAIL_WIDTH.roundToPx() }
    val bubbleGapPx = with(density) { BUBBLE_GAP.roundToPx() }
    val bubbleSizePx = with(density) { BUBBLE_SIZE.roundToPx() }

    Box(
        modifier = modifier
            .width(RAIL_OVERLAY_WIDTH)
            .onSizeChanged { layoutSize -> railHeightPx = layoutSize.height }
    ) {
        val highlightedRow = activeRow?.takeIf { it in rows.indices }
        if (highlightedRow != null && railHeightPx > 0) {
            val centerY = ((highlightedRow + 0.5f) / rows.size * railHeightPx).toInt()
            val bubbleY = (centerY - bubbleSizePx / 2)
                .coerceIn(0, (railHeightPx - bubbleSizePx).coerceAtLeast(0))
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(x = -(railWidthPx + bubbleGapPx), y = bubbleY) }
                    .size(BUBBLE_SIZE),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = rows[highlightedRow].bubbleLabel,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(RAIL_WIDTH)
                .pointerInput(sections, sectionStarts, rows, railHeightPx) {
                    if (railHeightPx <= 0) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        fun selectAt(y: Float) {
                            val row = ((y / railHeightPx) * rows.size).toInt()
                                .coerceIn(0, rows.lastIndex)
                            val sectionIndex = rows[row].sectionIndex
                            activeRow = row
                            if (sectionIndex != lastScrolledSection) {
                                lastScrolledSection = sectionIndex
                                haptics.performHapticFeedback(
                                    HapticFeedbackType.TextHandleMove
                                )
                                scope.launch {
                                    listState.scrollToItem(
                                        sectionStarts[sections[sectionIndex]] ?: 0
                                    )
                                }
                            }
                        }
                        try {
                            selectAt(down.position.y)
                            drag(down.id) { change ->
                                change.consume()
                                selectAt(change.position.y)
                            }
                        } finally {
                            activeRow = null
                            lastScrolledSection = -1
                        }
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly
        ) {
            rows.forEach { row ->
                Text(
                    text = row.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        lineHeight = 12.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
        }
    }
}

/** One row of the index rail together with the section it stands for. */
internal data class IndexRailRow(
    /** Text drawn on the rail, either a section label or [SKIPPED_LABEL]. */
    val label: String,
    /** Index into the full, untinned section list that this row scrolls to. */
    val sectionIndex: Int,
    /** Section label shown in the floating bubble while the row is pressed. */
    val bubbleLabel: String
)

/**
 * Builds the rows shown on the rail. Each row records the full-list section index it scrolls to,
 * so a press always lands on the section the row belongs to even when rows are thinned.
 *
 * The first and last sections are always kept, as are as many script boundary labels as fit and
 * a set of evenly spaced anchors. Rows standing for skipped sections show [SKIPPED_LABEL]; when
 * [sections] holds distinct labels no label is shown twice and the labels stay in list order.
 */
internal fun indexRailRows(sections: List<String>, slots: Int): List<IndexRailRow> {
    if (sections.isEmpty()) return emptyList()
    if (slots >= sections.size) {
        return sections.mapIndexed { index, label ->
            IndexRailRow(label = label, sectionIndex = index, bubbleLabel = label)
        }
    }
    val slotCount = slots.coerceAtLeast(1)
    val lastSection = sections.lastIndex
    val layout = railLayout(sections, slotCount)
    return layout.mapIndexed { slot, shown ->
        if (shown != UNSET_SECTION) {
            IndexRailRow(
                label = sections[shown],
                sectionIndex = shown,
                bubbleLabel = sections[shown]
            )
        } else {
            // A skipped row stands for the sections its two neighbours leave out, so it targets
            // the one sitting under the row's own position.
            val lower = (slot - 1 downTo 0)
                .firstOrNull { layout[it] != UNSET_SECTION }
                ?.let { layout[it] }
                ?: 0
            val upper = (slot + 1 until slotCount)
                .firstOrNull { layout[it] != UNSET_SECTION }
                ?.let { layout[it] }
                ?: lastSection
            val target = if (lower + 1 <= upper - 1) {
                val preferred = if (slotCount <= 1) {
                    0
                } else {
                    ((slot.toLong() * lastSection) / (slotCount - 1)).toInt()
                }
                preferred.coerceIn(lower + 1, upper - 1)
            } else {
                lower
            }
            IndexRailRow(
                label = SKIPPED_LABEL,
                sectionIndex = target,
                bubbleLabel = sections[target]
            )
        }
    }
}

/**
 * Maps each of [slotCount] rail rows to the full-list section index it displays, or
 * [UNSET_SECTION] when the row stands for a run of skipped sections.
 */
private fun railLayout(sections: List<String>, slotCount: Int): IntArray {
    val lastSection = sections.lastIndex
    // Tracks the section index shown in each slot; keeping indices instead of labels lets the
    // anchor pass tell which sections are already on the rail.
    val layout = IntArray(slotCount) { UNSET_SECTION }
    fun slotForSection(sectionIndex: Int): Int = if (sections.size <= 1) {
        0
    } else {
        (
            (sectionIndex.toLong() * (slotCount - 1) + lastSection / 2) / lastSection
            ).toInt().coerceIn(0, slotCount - 1)
    }
    layout[0] = 0
    if (slotCount > 1) layout[slotCount - 1] = lastSection
    var lastCategory = -1
    sections.forEachIndexed { index, label ->
        val category = sectionCategory(label)
        if (category != lastCategory) {
            val slot = slotForSection(index)
            if (layout[slot] == UNSET_SECTION) layout[slot] = index
            lastCategory = category
        }
    }
    val anchorCount = (slotCount + 1) / 2
    for (anchor in 0 until anchorCount) {
        val slot = if (anchorCount <= 1) {
            0
        } else {
            ((anchor.toLong() * (slotCount - 1)) / (anchorCount - 1)).toInt()
        }
        if (layout[slot] != UNSET_SECTION) continue
        // Stay strictly between the nearest filled slots on either side: that keeps the labels
        // ordered and skips sections that are already shown elsewhere on the rail.
        val lower = (slot - 1 downTo 0)
            .firstOrNull { layout[it] != UNSET_SECTION }
            ?.let { layout[it] }
            ?: -1
        val upper = (slot + 1 until slotCount)
            .firstOrNull { layout[it] != UNSET_SECTION }
            ?.let { layout[it] }
            ?: sections.size
        if (lower + 1 >= upper) continue
        val preferred = if (slotCount <= 1) {
            0
        } else {
            ((slot.toLong() * lastSection) / (slotCount - 1)).toInt()
        }
        layout[slot] = preferred.coerceIn(lower + 1, upper - 1)
    }
    return layout
}

private fun sectionCategory(label: String): Int = when {
    label == JapaneseSortText.SECTION_KANJI -> JapaneseSortText.CATEGORY_KANJI
    label == JapaneseSortText.SECTION_HANGUL -> JapaneseSortText.CATEGORY_HANGUL
    label == JapaneseSortText.SECTION_OTHER -> JapaneseSortText.CATEGORY_OTHER
    label.length == 1 && label[0].uppercaseChar() in 'A'..'Z' ->
        JapaneseSortText.CATEGORY_LATIN
    else -> JapaneseSortText.CATEGORY_KANA
}
