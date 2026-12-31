package app.curetto.player.core.model

/**
 * Resolves sibling folder artwork (for example `cover.jpg` or `folder.png`) for a track's audio
 * content URI so system media surfaces match in-app artwork loading without depending on
 * `:core:designsystem`.
 */
interface SiblingArtworkResolver {
    suspend fun <T : Any> decodeSiblingArtwork(audioContentUri: String, decode: (String) -> T?): T?
}
