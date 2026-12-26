package app.curetto.player.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R
import app.curetto.player.core.model.LrcLine

private val LYRIC_LINE_HORIZONTAL_PADDING = 12.dp
private val LYRIC_LINE_VERTICAL_PADDING = 4.dp
private val LYRIC_TRANSLATION_SPACING = 2.dp
private val LYRIC_SLOT_GAP = 6.dp

/**
 * Two centered lyric lines: the active line is highlighted and, when [showNextLine] is true, the
 * following line is shown as a faded preview. Tapping a line seeks to it via [onLineClick]. The
 * active line renders its [LrcLine.primaryText], optional [LrcLine.transliterationText]
 * (pronunciation), and optional [LrcLine.secondaryText] (translation) in that order. The preview
 * renders only the next line's primary text, without transliteration or translation.
 *
 * The view keeps one fixed outer height across tracks and lyric shapes: empty lyrics, one-line
 * LRC, two-line LRC, and three-line TTML all occupy the same frame, whether or not the song has
 * transliteration or translation. The height comes from an invisible, semantics-free placeholder
 * stack inside the frame that always reserves the active row's primary, transliteration, and
 * translation slots plus, when [showNextLine] is true, the [LYRIC_SLOT_GAP] and the next row's
 * primary slot. No dp height is hardcoded: each text line uses a slot fixed to its style's line
 * height (via `fixedLineHeightSlot`), so the frame follows the platform's line-height rounding and
 * font scale while staying stable across fallback-font metrics. Real content is centered
 * vertically inside that fixed frame; the empty-state [emptyText] is centered in the same frame
 * as well.
 *
 * [showNextLine] defaults to true for backward compatibility. When it is false, the next-line
 * preview and its reserved slot are omitted, and the fixed height shrinks to the active row's
 * three-layer footprint. Within one track, the active row still reserves transliteration or
 * translation slots based on whether any line uses them, so switching to a line such as an
 * instrumental marker does not shift the active row inside the frame. Each row is one line high
 * and long lines scroll horizontally via [MarqueeText] instead of wrapping.
 */
@Composable
fun TwoLineLyricsView(
    lines: List<LrcLine>,
    currentTimeMs: Long,
    onLineClick: (LrcLine) -> Unit,
    modifier: Modifier = Modifier,
    emptyText: String = stringResource(R.string.no_lyrics),
    showNextLine: Boolean = true
) {
    val currentIndex = remember(lines, currentTimeMs) {
        if (lines.isEmpty()) {
            -1
        } else {
            val index = lines.indexOfLast { it.startTimeMs <= currentTimeMs }
            if (index < 0) 0 else index
        }
    }
    val hasTransliteration = remember(lines) {
        lines.any { !it.transliterationText.isNullOrBlank() }
    }
    val hasTranslations = remember(lines) {
        lines.any { !it.secondaryText.isNullOrBlank() }
    }
    val activeStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    val nextStyle = MaterialTheme.typography.bodyMedium
    val transliterationStyle = MaterialTheme.typography.labelSmall
    val translationStyle = MaterialTheme.typography.bodySmall
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LyricSlotSizer(
                style = activeStyle,
                transliterationStyle = transliterationStyle,
                translationStyle = translationStyle,
                modifier = Modifier.fillMaxWidth()
            )
            if (showNextLine) {
                Spacer(modifier = Modifier.height(LYRIC_SLOT_GAP))
                LyricSlotSizer(
                    style = nextStyle,
                    transliterationStyle = null,
                    translationStyle = null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (currentIndex < 0) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                val current = lines[currentIndex]
                LyricLine(
                    primaryText = current.primaryText,
                    transliterationText = current.transliterationText,
                    secondaryText = current.secondaryText,
                    style = activeStyle,
                    transliterationStyle = transliterationStyle,
                    translationStyle = translationStyle,
                    highlighted = true,
                    reserveTransliteration = hasTransliteration,
                    reserveTranslation = hasTranslations,
                    enabled = true,
                    onClick = { onLineClick(current) },
                    modifier = Modifier.fillMaxWidth()
                )
                if (showNextLine) {
                    Spacer(modifier = Modifier.height(LYRIC_SLOT_GAP))
                    val next = lines.getOrNull(currentIndex + 1)
                    LyricLine(
                        primaryText = next?.primaryText,
                        transliterationText = null,
                        secondaryText = null,
                        style = nextStyle,
                        transliterationStyle = transliterationStyle,
                        translationStyle = translationStyle,
                        highlighted = false,
                        reserveTransliteration = false,
                        reserveTranslation = false,
                        enabled = next != null,
                        onClick = { next?.let(onLineClick) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricLine(
    primaryText: String?,
    transliterationText: String?,
    secondaryText: String?,
    style: TextStyle,
    transliterationStyle: TextStyle,
    translationStyle: TextStyle,
    highlighted: Boolean,
    reserveTransliteration: Boolean,
    reserveTranslation: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = if (highlighted) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    }
    val transliterationColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
    val translationColor = if (highlighted) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    }
    val primary = primaryText?.replace('\n', ' ')
    val transliteration = transliterationText
        ?.takeIf { it.isNotBlank() }
        ?.replace("\n", " / ")
    val translation = secondaryText
        ?.takeIf { it.isNotBlank() }
        ?.replace("\n", " / ")
    val clickableModifier = if (enabled) Modifier.clickable(onClick = onClick) else Modifier
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .then(clickableModifier)
    ) {
        LyricSlotSizer(
            style = style,
            transliterationStyle = transliterationStyle.takeIf { reserveTransliteration },
            translationStyle = translationStyle.takeIf { reserveTranslation },
            modifier = Modifier.fillMaxWidth()
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LYRIC_LINE_HORIZONTAL_PADDING,
                    vertical = LYRIC_LINE_VERTICAL_PADDING
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            if (primary != null) {
                MarqueeText(
                    text = primary,
                    style = style,
                    color = primaryColor
                )
            }
            if (reserveTransliteration && transliteration != null) {
                Spacer(modifier = Modifier.height(LYRIC_TRANSLATION_SPACING))
                MarqueeText(
                    text = transliteration,
                    style = transliterationStyle,
                    color = transliterationColor
                )
            }
            if (reserveTranslation && translation != null) {
                Spacer(modifier = Modifier.height(LYRIC_TRANSLATION_SPACING))
                MarqueeText(
                    text = translation,
                    style = translationStyle,
                    color = translationColor
                )
            }
        }
    }
}

/**
 * Invisible, semantics-free copy of one lyric row that always keeps the row's fixed height, even
 * while the real text is shorter, a slot is unused, or the next-line slot is empty. Placeholder
 * lines are ordered primary, transliteration, translation, mirroring the active row, and an
 * optional slot is reserved only when [transliterationStyle] or [translationStyle] is non-null.
 * This relies on the theme's text styles defining a line height, as theme typography styles do.
 */
@Composable
private fun LyricSlotSizer(
    style: TextStyle,
    transliterationStyle: TextStyle?,
    translationStyle: TextStyle?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .alpha(0f)
            .clearAndSetSemantics { }
            .padding(vertical = LYRIC_LINE_VERTICAL_PADDING),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "A",
            style = style,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.fixedLineHeightSlot(style)
        )
        if (transliterationStyle != null) {
            Spacer(modifier = Modifier.height(LYRIC_TRANSLATION_SPACING))
            Text(
                text = "A",
                style = transliterationStyle,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.fixedLineHeightSlot(transliterationStyle)
            )
        }
        if (translationStyle != null) {
            Spacer(modifier = Modifier.height(LYRIC_TRANSLATION_SPACING))
            Text(
                text = "A",
                style = translationStyle,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.fixedLineHeightSlot(translationStyle)
            )
        }
    }
}
