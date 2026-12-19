package app.curetto.player.core.designsystem.theme

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import app.curetto.player.core.designsystem.image.AudioArtwork
import app.curetto.player.core.model.ArtworkColorMode
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.toBitmap
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Curetto Material 3 Expressive theme.
 *
 * @param artwork current cover artwork; in [ArtworkColorMode.VIBRANT_FIRST] its 112px thumbnail is
 * sampled and turned into a vibrant seed scheme. Pass null to use the fallback scheme.
 * @param artworkColorMode VIBRANT_FIRST derives colors from [artwork]; SYSTEM_DYNAMIC follows the
 * wallpaper on Android 12+ and falls back to the default scheme below that.
 * @param seedColor optional explicit seed that overrides cover extraction in VIBRANT_FIRST mode.
 */
@Composable
fun CurettoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    artwork: AudioArtwork? = null,
    artworkColorMode: ArtworkColorMode = ArtworkColorMode.VIBRANT_FIRST,
    seedColor: Color? = null,
    content: @Composable () -> Unit
) {
    val target = when {
        artworkColorMode == ArtworkColorMode.SYSTEM_DYNAMIC -> rememberSystemDynamicColorScheme(
            darkTheme
        )
        seedColor != null -> remember(seedColor, darkTheme) {
            seedColorScheme(seedColor.toArgb(), darkTheme)
        }
        else -> {
            val seed = rememberArtworkSeedColor(artwork)
            remember(seed, darkTheme) {
                if (seed !=
                    null
                ) {
                    seedColorScheme(seed.toArgb(), darkTheme)
                } else {
                    defaultColorScheme(darkTheme)
                }
            }
        }
    }
    val colorScheme = animateColorScheme(target)
    MaterialExpressiveTheme(colorScheme = colorScheme, content = content)
}

/**
 * Cover-derived color scheme with animated transitions. Screens that are not wrapped in
 * [CurettoTheme] can use this to build a local gradient (e.g. the now-playing background).
 */
@Composable
fun rememberArtworkColorScheme(
    artwork: AudioArtwork?,
    colorMode: ArtworkColorMode,
    darkTheme: Boolean = isSystemInDarkTheme()
): ColorScheme {
    val target = when (colorMode) {
        ArtworkColorMode.SYSTEM_DYNAMIC -> rememberSystemDynamicColorScheme(darkTheme)
        ArtworkColorMode.VIBRANT_FIRST -> {
            val seed = rememberArtworkSeedColor(artwork)
            remember(seed, darkTheme) {
                if (seed !=
                    null
                ) {
                    seedColorScheme(seed.toArgb(), darkTheme)
                } else {
                    defaultColorScheme(darkTheme)
                }
            }
        }
    }
    return animateColorScheme(target)
}

/**
 * Loads a tiny 112x112 cover bitmap for [artwork] through the Curetto Coil loader and extracts a
 * vibrant seed color with Material color utilities. Runs off the main thread; the result is null
 * until loaded or when the track has no artwork.
 */
@Composable
fun rememberArtworkSeedColor(artwork: AudioArtwork?): Color? {
    val context = LocalPlatformContext.current
    val imageLoader = SingletonImageLoader.get(context)
    val key = artwork?.takeIf { it.isUsable }
    return produceState<Color?>(initialValue = null, key1 = key) {
        if (key == null) {
            value = null
            return@produceState
        }
        val request = ImageRequest.Builder(context)
            .data(key)
            .size(112, 112)
            .build()
        val seedArgb = runCatching {
            val image = imageLoader.execute(request).image
            if (image == null) {
                null
            } else {
                withContext(Dispatchers.Default) {
                    extractSeedArgb(image.toBitmap())
                }
            }
        }.getOrNull()
        value = seedArgb?.let { Color(it) }
    }.value
}

/** Smoothly animates every color role that changes with the current artwork. */
@Composable
fun animateColorScheme(target: ColorScheme, durationMillis: Int = 600): ColorScheme = target.copy(
    primary = animatedColor(target.primary, durationMillis),
    onPrimary = animatedColor(target.onPrimary, durationMillis),
    primaryContainer = animatedColor(target.primaryContainer, durationMillis),
    onPrimaryContainer = animatedColor(target.onPrimaryContainer, durationMillis),
    inversePrimary = animatedColor(target.inversePrimary, durationMillis),
    secondary = animatedColor(target.secondary, durationMillis),
    onSecondary = animatedColor(target.onSecondary, durationMillis),
    secondaryContainer = animatedColor(target.secondaryContainer, durationMillis),
    onSecondaryContainer = animatedColor(target.onSecondaryContainer, durationMillis),
    tertiary = animatedColor(target.tertiary, durationMillis),
    onTertiary = animatedColor(target.onTertiary, durationMillis),
    tertiaryContainer = animatedColor(target.tertiaryContainer, durationMillis),
    onTertiaryContainer = animatedColor(target.onTertiaryContainer, durationMillis),
    background = animatedColor(target.background, durationMillis),
    onBackground = animatedColor(target.onBackground, durationMillis),
    surface = animatedColor(target.surface, durationMillis),
    onSurface = animatedColor(target.onSurface, durationMillis),
    surfaceVariant = animatedColor(target.surfaceVariant, durationMillis),
    onSurfaceVariant = animatedColor(target.onSurfaceVariant, durationMillis),
    surfaceTint = animatedColor(target.surfaceTint, durationMillis),
    inverseSurface = animatedColor(target.inverseSurface, durationMillis),
    inverseOnSurface = animatedColor(target.inverseOnSurface, durationMillis),
    error = animatedColor(target.error, durationMillis),
    onError = animatedColor(target.onError, durationMillis),
    errorContainer = animatedColor(target.errorContainer, durationMillis),
    onErrorContainer = animatedColor(target.onErrorContainer, durationMillis),
    outline = animatedColor(target.outline, durationMillis),
    outlineVariant = animatedColor(target.outlineVariant, durationMillis),
    scrim = animatedColor(target.scrim, durationMillis),
    surfaceBright = animatedColor(target.surfaceBright, durationMillis),
    surfaceDim = animatedColor(target.surfaceDim, durationMillis),
    surfaceContainerLowest = animatedColor(target.surfaceContainerLowest, durationMillis),
    surfaceContainerLow = animatedColor(target.surfaceContainerLow, durationMillis),
    surfaceContainer = animatedColor(target.surfaceContainer, durationMillis),
    surfaceContainerHigh = animatedColor(target.surfaceContainerHigh, durationMillis),
    surfaceContainerHighest = animatedColor(target.surfaceContainerHighest, durationMillis),
    primaryFixed = animatedColor(target.primaryFixed, durationMillis),
    primaryFixedDim = animatedColor(target.primaryFixedDim, durationMillis),
    onPrimaryFixed = animatedColor(target.onPrimaryFixed, durationMillis),
    onPrimaryFixedVariant = animatedColor(target.onPrimaryFixedVariant, durationMillis),
    secondaryFixed = animatedColor(target.secondaryFixed, durationMillis),
    secondaryFixedDim = animatedColor(target.secondaryFixedDim, durationMillis),
    onSecondaryFixed = animatedColor(target.onSecondaryFixed, durationMillis),
    onSecondaryFixedVariant = animatedColor(target.onSecondaryFixedVariant, durationMillis),
    tertiaryFixed = animatedColor(target.tertiaryFixed, durationMillis),
    tertiaryFixedDim = animatedColor(target.tertiaryFixedDim, durationMillis),
    onTertiaryFixed = animatedColor(target.onTertiaryFixed, durationMillis),
    onTertiaryFixedVariant = animatedColor(target.onTertiaryFixedVariant, durationMillis)
)

@Composable
private fun animatedColor(target: Color, durationMillis: Int): Color = animateColorAsState(
    targetValue = target,
    animationSpec = tween(durationMillis = durationMillis),
    label = "curettoColor"
).value

@Composable
private fun rememberSystemDynamicColorScheme(darkTheme: Boolean): ColorScheme {
    val context = LocalContext.current
    return remember(context, darkTheme) { systemDynamicColorScheme(context, darkTheme) }
}

private fun systemDynamicColorScheme(context: Context, darkTheme: Boolean): ColorScheme =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        defaultColorScheme(darkTheme)
    }

internal fun extractSeedArgb(bitmap: Bitmap): Int? {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val quantized = QuantizerCelebi.quantize(pixels, 128)
    return Score.score(quantized, 1, CurettoDefaultSeedArgb, true).firstOrNull()
}
