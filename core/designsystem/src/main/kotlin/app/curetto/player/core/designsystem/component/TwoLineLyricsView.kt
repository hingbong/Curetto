package app.curetto.player.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R
import app.curetto.player.core.model.LrcLine

/**
 * Two centered lyric lines: the active line is highlighted and the following line is shown as a
 * faded preview. Tapping a line seeks to it via [onLineClick]. A [LrcLine.secondaryText]
 * (translation) is rendered under its primary line.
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
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (currentIndex < 0) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            return@Column
        }
        val current = lines[currentIndex]
        LyricLine(
            line = current,
            highlighted = true,
            onClick = { onLineClick(current) },
            modifier = Modifier.fillMaxWidth()
        )
        val next = lines.getOrNull(currentIndex + 1)
        if (next != null) {
            Spacer(modifier = Modifier.height(6.dp))
            LyricLine(
                line = next,
                highlighted = false,
                onClick = { onLineClick(next) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun LyricLine(
    line: LrcLine,
    highlighted: Boolean,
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
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = line.primaryText,
            style = if (highlighted) {
                MaterialTheme.typography.titleMedium
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = primaryColor,
            fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        val secondary = line.secondaryText?.takeIf { it.isNotBlank() }
        if (secondary != null) {
            Text(
                text = secondary,
                style = MaterialTheme.typography.bodySmall,
                color = secondaryColor,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
            )
        }
    }
}
