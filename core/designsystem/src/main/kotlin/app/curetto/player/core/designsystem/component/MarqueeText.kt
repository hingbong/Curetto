package app.curetto.player.core.designsystem.component

import androidx.compose.foundation.basicMarquee
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

/**
 * One-line text for player surfaces that changes with the current track. Text that fits the
 * available width stays still; text that does not fit scrolls continuously instead of wrapping or
 * being cut to an ellipsis, so the surrounding controls keep their position.
 *
 * The node always occupies the style's line height, so taller fallback-font metrics (for example
 * CJK glyphs) never change the height of the slot between tracks.
 *
 * The marquee measures its content with an unbounded width and then shrinks the node to the text
 * width, so this has to sit in a width-bounded container (a `weight(1f)` slot, a parent with
 * `fillMaxWidth()`, ...) and is centered by that parent's horizontal alignment. Do not pass
 * `fillMaxWidth()` in [modifier]: it forces the node to the full width and short text would no
 * longer be centered.
 */
@Composable
fun MarqueeText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified
) {
    Text(
        text = text,
        style = style,
        color = color,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .fixedLineHeightSlot(style)
            .basicMarquee(iterations = Int.MAX_VALUE)
    )
}
