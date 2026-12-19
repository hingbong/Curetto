package app.curetto.player.core.designsystem.image

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import app.curetto.player.core.designsystem.R
import coil3.compose.AsyncImage

/**
 * Album artwork backed by [AudioArtworkFetcher] (embedded PICTURE/APIC blocks).
 *
 * Give it a bounded [modifier] (e.g. `Modifier.size(56.dp)` or
 * `Modifier.fillMaxWidth().aspectRatio(1f)`); Coil uses those layout constraints as the request
 * size in pixels, so artwork is always downsampled to the control that displays it.
 */
@Composable
fun CurettoArtwork(
    contentUri: String?,
    albumKey: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    placeholder: Painter? = null,
    error: Painter? = null,
    clipToBounds: Boolean = true
) {
    CurettoArtwork(
        model = AudioArtwork(contentUri = contentUri, albumKey = albumKey),
        contentDescription = contentDescription,
        modifier = modifier,
        shape = shape,
        contentScale = contentScale,
        alignment = alignment,
        placeholder = placeholder,
        error = error,
        clipToBounds = clipToBounds
    )
}

@Composable
fun CurettoArtwork(
    model: AudioArtwork,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    placeholder: Painter? = null,
    error: Painter? = null,
    clipToBounds: Boolean = true
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_music_note),
            contentDescription = if (model.isUsable) null else contentDescription,
            modifier = Modifier.fillMaxSize(0.35f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        )
        if (model.isUsable) {
            AsyncImage(
                model = model,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                placeholder = placeholder,
                error = error,
                alignment = alignment,
                contentScale = contentScale,
                clipToBounds = clipToBounds
            )
        }
    }
}
