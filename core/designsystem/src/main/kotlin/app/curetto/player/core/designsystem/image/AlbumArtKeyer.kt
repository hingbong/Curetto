package app.curetto.player.core.designsystem.image

import coil3.key.Keyer
import coil3.request.Options

/**
 * Reuses one memory-cache entry per album. Coil appends the requested size to this key, so
 * thumbnails of different sizes never collide.
 */
class AlbumArtKeyer : Keyer<AudioArtwork> {
    override fun key(data: AudioArtwork, options: Options): String? {
        val albumKey = data.albumKey.trim()
        if (albumKey.isNotEmpty()) return "curetto_album:$albumKey"
        val uri = data.contentUri?.trim().orEmpty().ifEmpty {
            data.fallbackContentUri?.trim().orEmpty()
        }
        return uri.takeIf { it.isNotEmpty() }?.let { "curetto_uri:$it" }
    }
}
