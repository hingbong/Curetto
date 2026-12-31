package app.curetto.player.feature.library

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.curetto.player.core.designsystem.theme.CurettoTheme

@Composable
fun LibrarySearchPreview(atLibraryRoot: Boolean = true) {
    var query by remember { mutableStateOf("東京") }
    CurettoTheme {
        Surface {
            LibrarySearchField(
                query = query,
                onQueryChange = { query = it },
                compactHeight = true,
                atLibraryRoot = atLibraryRoot
            )
        }
    }
}
