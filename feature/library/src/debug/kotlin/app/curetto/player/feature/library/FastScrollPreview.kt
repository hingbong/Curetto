package app.curetto.player.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.theme.CurettoTheme
import app.curetto.player.feature.library.components.DraggableFastScrollbar

@Composable
fun FastScrollPreview() {
    CurettoTheme {
        Surface {
            Box(modifier = Modifier.fillMaxSize()) {
                val state = rememberLazyListState()
                LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
                    items(500) { index ->
                        Text(
                            text = (index + 1).toString(),
                            modifier = Modifier
                                .padding(16.dp)
                                .testTag("preview_row_$index")
                        )
                    }
                }
                DraggableFastScrollbar(
                    listState = state,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                )
            }
        }
    }
}
