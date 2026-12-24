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
private const val SKIPPED_LABEL = "·"
private const val UNSET_SECTION = -1

/**
 * Draggable fast index rail with a floating section bubble.
 *
 * [sections] holds the section labels in list order and [sectionStarts] maps each label to the
 * LazyColumn item index of its header. Touch coordinates always map across the full sections
 * list; only the displayed labels are thinned when the rail is too short for one slot per
 * section. The caller is expected to supply the spacing that keeps the rail clear of the
 * mini player in [modifier].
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
    var activeSectionIndex by remember { mutableStateOf<Int?>(null) }
    var lastScrolledIndex by remember { mutableIntStateOf(-1) }

    val slotHeightPx = with(density) { SLOT_HEIGHT.toPx() }
    val maxSlots = if (railHeightPx <= 0) {
        sections.size
    } else {
        (railHeightPx / slotHeightPx).toInt().coerceAtLeast(1)
    }
    val displaySections = remember(sections, maxSlots) {
        if (sections.size <= maxSlots) sections else thinnedSections(sections, maxSlots)
    }
    val railWidthPx = with(density) { RAIL_WIDTH.roundToPx() }
    val bubbleGapPx = with(density) { BUBBLE_GAP.roundToPx() }
    val bubbleSizePx = with(density) { BUBBLE_SIZE.roundToPx() }

    Box(
        modifier = modifier
            .width(RAIL_OVERLAY_WIDTH)
            .onSizeChanged { layoutSize -> railHeightPx = layoutSize.height }
    ) {
        val activeIndex = activeSectionIndex
        if (activeIndex != null && railHeightPx > 0) {
            val centerY = ((activeIndex + 0.5f) / sections.size * railHeightPx).toInt()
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
                        text = sections[activeIndex],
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
                .pointerInput(sections, sectionStarts, railHeightPx) {
                    if (railHeightPx <= 0) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        fun selectAt(y: Float) {
                            val idx = ((y / railHeightPx) * sections.size).toInt()
                                .coerceIn(0, sections.lastIndex)
                            activeSectionIndex = idx
                            if (idx != lastScrolledIndex) {
                                lastScrolledIndex = idx
                                haptics.performHapticFeedback(
                                    HapticFeedbackType.TextHandleMove
                                )
                                scope.launch {
                                    listState.scrollToItem(
                                        sectionStarts[sections[idx]] ?: 0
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
                            activeSectionIndex = null
                            lastScrolledIndex = -1
                        }
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly
        ) {
            displaySections.forEach { label ->
                Text(
                    text = label,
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

/**
 * Compresses [sections] into [slots] display rows, keeping the first, last and each script
 * boundary label, plus evenly spaced anchors. Slots that represent skipped sections show
 * [SKIPPED_LABEL]. Every section appears at most once and the labels always stay in list order,
 * so the rail never shows the same label twice.
 */
internal fun thinnedSections(sections: List<String>, slots: Int): List<String> {
    if (sections.isEmpty()) return emptyList()
    if (slots >= sections.size) return sections
    val slotCount = slots.coerceAtLeast(1)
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
    return layout.map { index ->
        if (index == UNSET_SECTION) SKIPPED_LABEL else sections[index]
    }
}

private fun sectionCategory(label: String): Int = when {
    label == JapaneseSortText.SECTION_KANJI -> JapaneseSortText.CATEGORY_KANJI
    label == JapaneseSortText.SECTION_HANGUL -> JapaneseSortText.CATEGORY_HANGUL
    label == JapaneseSortText.SECTION_OTHER -> JapaneseSortText.CATEGORY_OTHER
    label.length == 1 && label[0].uppercaseChar() in 'A'..'Z' ->
        JapaneseSortText.CATEGORY_LATIN
    else -> JapaneseSortText.CATEGORY_KANA
}
