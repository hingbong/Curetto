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
 * Two centered lyric lines: the active line is highlighted and the following line is shown as a
 * faded preview. Tapping a line seeks to it via [onLineClick]. A [LrcLine.secondaryText]
 * (translation) is rendered under its primary line.
 *
 * The preview keeps a fixed footprint while the track plays. Each row is one line high and long
 * lines scroll horizontally via [MarqueeText] instead of wrapping; the next-line slot is always
 * reserved, and tracks with translations reserve one translation line under both rows. The slot
 * heights are driven by invisible placeholder text with the same styles, so they follow the
 * platform's line-height rounding and font scaling exactly.
 */
@Composable
fun TwoLineLyricsView(
    lines: List<LrcLine>,
    currentTimeMs: Long,
    onLineClick: (LrcLine) -> Unit,
    modifier: Modifier = Modifier,
    emptyText: String = stringResource(R.string.no_lyrics)
) {
    val currentIndex = remember(lines, currentTimeMs) {
        if (lines.isEmpty()) {
            -1
        } else {
            val index = lines.indexOfLast { it.startTimeMs <= currentTimeMs }
            if (index < 0) 0 else index
        }
    }
    val hasTranslations = remember(lines) {
        lines.any { !it.secondaryText.isNullOrBlank() }
    }
    val activeStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    val nextStyle = MaterialTheme.typography.bodyMedium
    val translationStyle = MaterialTheme.typography.bodySmall
    if (currentIndex < 0) {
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
                    translationStyle = null,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(LYRIC_SLOT_GAP))
                LyricSlotSizer(
                    style = nextStyle,
                    translationStyle = null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
        return
    }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val current = lines[currentIndex]
        LyricLine(
            primaryText = current.primaryText,
            secondaryText = current.secondaryText,
            style = activeStyle,
            translationStyle = translationStyle,
            highlighted = true,
            reserveTranslation = hasTranslations,
            enabled = true,
            onClick = { onLineClick(current) },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(LYRIC_SLOT_GAP))
        val next = lines.getOrNull(currentIndex + 1)
        LyricLine(
            primaryText = next?.primaryText,
            secondaryText = next?.secondaryText,
            style = nextStyle,
            translationStyle = translationStyle,
            highlighted = false,
            reserveTranslation = hasTranslations,
            enabled = next != null,
            onClick = { next?.let(onLineClick) },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun LyricLine(
    primaryText: String?,
    secondaryText: String?,
    style: TextStyle,
    translationStyle: TextStyle,
    highlighted: Boolean,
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
    val secondaryColor = if (highlighted) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    }
    val primary = primaryText?.replace('\n', ' ')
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
            if (reserveTranslation && translation != null) {
                Spacer(modifier = Modifier.height(LYRIC_TRANSLATION_SPACING))
                MarqueeText(
                    text = translation,
                    style = translationStyle,
                    color = secondaryColor
                )
            }
        }
    }
}

/**
 * Invisible, semantics-free copy of one lyric row that always keeps the row's one-line height,
 * even while the real text is shorter or the next-line slot is empty. This relies on the theme's
 * text styles defining a line height, as every Material3 typography style does.
 */
@Composable
private fun LyricSlotSizer(
    style: TextStyle,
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
            softWrap = false
        )
        if (translationStyle != null) {
            Spacer(modifier = Modifier.height(LYRIC_TRANSLATION_SPACING))
            Text(
                text = "A",
                style = translationStyle,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
