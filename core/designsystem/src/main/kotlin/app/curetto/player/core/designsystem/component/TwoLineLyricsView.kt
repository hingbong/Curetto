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
 * faded preview. Tapping a line seeks to it via [onLineClick]. The active line renders its
 * [LrcLine.primaryText], optional [LrcLine.transliterationText] (pronunciation), and optional
 * [LrcLine.secondaryText] (translation) in that order. The preview renders only the next line's
 * primary text and translation, without transliteration, so the preview block stays compact.
 *
 * The preview keeps a fixed footprint while the track plays. Each row is one line high and long
 * lines scroll horizontally via [MarqueeText] instead of wrapping; the next-line slot is always
 * reserved. When any line in the song has transliteration or translation, the matching slot is
 * reserved on the active row while the preview only reserves a translation slot, so switching to
 * a line such as an instrumental marker does not make the cover or controls jump vertically. Slot
 * heights are driven by invisible placeholder text with the same styles, in primary,
 * transliteration, translation order, so they follow the platform's line-height rounding and font
 * scaling exactly.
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
                    transliterationStyle = null,
                    translationStyle = null,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(LYRIC_SLOT_GAP))
                LyricSlotSizer(
                    style = nextStyle,
                    transliterationStyle = null,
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
        Spacer(modifier = Modifier.height(LYRIC_SLOT_GAP))
        val next = lines.getOrNull(currentIndex + 1)
        LyricLine(
            primaryText = next?.primaryText,
            transliterationText = null,
            secondaryText = next?.secondaryText,
            style = nextStyle,
            transliterationStyle = transliterationStyle,
            translationStyle = translationStyle,
            highlighted = false,
            reserveTransliteration = false,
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
            softWrap = false
        )
        if (transliterationStyle != null) {
            Spacer(modifier = Modifier.height(LYRIC_TRANSLATION_SPACING))
            Text(
                text = "A",
                style = transliterationStyle,
                maxLines = 1,
                softWrap = false
            )
        }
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
