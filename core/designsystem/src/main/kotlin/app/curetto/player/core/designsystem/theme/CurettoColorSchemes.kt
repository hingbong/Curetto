package app.curetto.player.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.expressiveDarkColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.materialkolor.dynamiccolor.DynamicColor
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeVibrant

/** Fallback Curetto seed used before any artwork is loaded. */
val CurettoDefaultSeedArgb: Int = 0xFF6750A4.toInt()

/** Material 3 Expressive fallback scheme (no artwork / no dynamic color available). */
fun defaultColorScheme(darkTheme: Boolean): ColorScheme =
    if (darkTheme) expressiveDarkColorScheme() else expressiveLightColorScheme()

/**
 * Builds a full Material 3 [ColorScheme] from a single ARGB seed via material-color-utilities.
 * Vibrant palettes give cover art a saturated, readable theme in the VIBRANT_FIRST color mode.
 */
fun seedColorScheme(seedArgb: Int, darkTheme: Boolean): ColorScheme {
    val dynamicScheme = SchemeVibrant(
        sourceColorHctList = listOf(Hct.fromInt(seedArgb)),
        isDark = darkTheme,
        contrastLevel = 0.0
    )
    val colors = MaterialDynamicColors()
    fun DynamicColor.resolve(): Color = Color(getArgb(dynamicScheme))

    val base = if (darkTheme) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = colors.primary.resolve(),
        onPrimary = colors.onPrimary.resolve(),
        primaryContainer = colors.primaryContainer.resolve(),
        onPrimaryContainer = colors.onPrimaryContainer.resolve(),
        inversePrimary = colors.inversePrimary.resolve(),
        secondary = colors.secondary.resolve(),
        onSecondary = colors.onSecondary.resolve(),
        secondaryContainer = colors.secondaryContainer.resolve(),
        onSecondaryContainer = colors.onSecondaryContainer.resolve(),
        tertiary = colors.tertiary.resolve(),
        onTertiary = colors.onTertiary.resolve(),
        tertiaryContainer = colors.tertiaryContainer.resolve(),
        onTertiaryContainer = colors.onTertiaryContainer.resolve(),
        background = colors.background.resolve(),
        onBackground = colors.onBackground.resolve(),
        surface = colors.surface.resolve(),
        onSurface = colors.onSurface.resolve(),
        surfaceVariant = colors.surfaceVariant.resolve(),
        onSurfaceVariant = colors.onSurfaceVariant.resolve(),
        surfaceTint = colors.surfaceTint.resolve(),
        inverseSurface = colors.inverseSurface.resolve(),
        inverseOnSurface = colors.inverseOnSurface.resolve(),
        error = colors.error.resolve(),
        onError = colors.onError.resolve(),
        errorContainer = colors.errorContainer.resolve(),
        onErrorContainer = colors.onErrorContainer.resolve(),
        outline = colors.outline.resolve(),
        outlineVariant = colors.outlineVariant.resolve(),
        scrim = colors.scrim.resolve(),
        surfaceBright = colors.surfaceBright.resolve(),
        surfaceDim = colors.surfaceDim.resolve(),
        surfaceContainerLowest = colors.surfaceContainerLowest.resolve(),
        surfaceContainerLow = colors.surfaceContainerLow.resolve(),
        surfaceContainer = colors.surfaceContainer.resolve(),
        surfaceContainerHigh = colors.surfaceContainerHigh.resolve(),
        surfaceContainerHighest = colors.surfaceContainerHighest.resolve(),
        primaryFixed = colors.primaryFixed.resolve(),
        primaryFixedDim = colors.primaryFixedDim.resolve(),
        onPrimaryFixed = colors.onPrimaryFixed.resolve(),
        onPrimaryFixedVariant = colors.onPrimaryFixedVariant.resolve(),
        secondaryFixed = colors.secondaryFixed.resolve(),
        secondaryFixedDim = colors.secondaryFixedDim.resolve(),
        onSecondaryFixed = colors.onSecondaryFixed.resolve(),
        onSecondaryFixedVariant = colors.onSecondaryFixedVariant.resolve(),
        tertiaryFixed = colors.tertiaryFixed.resolve(),
        tertiaryFixedDim = colors.tertiaryFixedDim.resolve(),
        onTertiaryFixed = colors.onTertiaryFixed.resolve(),
        onTertiaryFixedVariant = colors.onTertiaryFixedVariant.resolve()
    )
}
