package app.curetto.player.core.designsystem.image

import androidx.compose.runtime.Immutable

/**
 * Coil model for artwork that is embedded inside (or stored next to) an audio file.
 *
 * [contentUri] is the audio file's content URI. [albumKey] only contributes to the memory cache
 * key so that every track of the same album shares one thumbnail. [fallbackContentUri] is an
 * optional image URI used when the audio file has no embedded picture and no sibling cover can be
 * found.
 */
@Immutable
data class AudioArtwork(
    val contentUri: String? = null,
    val albumKey: String = "",
    val fallbackContentUri: String? = null
) {
    val isUsable: Boolean
        get() = !contentUri.isNullOrBlank() || !fallbackContentUri.isNullOrBlank()
}
