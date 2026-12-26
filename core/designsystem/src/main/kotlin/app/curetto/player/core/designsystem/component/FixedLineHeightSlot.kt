package app.curetto.player.core.designsystem.component

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit

/**
 * Reserves a vertical slot exactly as tall as [style]'s line height.
 *
 * Fallback fonts can have taller vertical metrics than the style's line height (for example CJK
 * fallback fonts on Android). Measuring the content without a height cap keeps those glyphs
 * unclipped and vertically centered inside the slot instead of letting them expand the
 * surrounding layout.
 */
@Composable
fun Modifier.fixedLineHeightSlot(style: TextStyle): Modifier {
    val density = LocalDensity.current
    val lineHeight = style.lineHeight
    if (lineHeight == TextUnit.Unspecified) return this
    val slotHeight = with(density) { lineHeight.toDp() }
    return height(slotHeight)
        .wrapContentHeight(Alignment.CenterVertically, unbounded = true)
}
