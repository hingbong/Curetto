package app.curetto.player.core.scanner

/**
 * Metadata extracted by the pure-Kotlin binary tag readers.
 *
 * [audioStartOffset] and [audioEndOffset] delimit the raw audio frames inside the container.
 * [FingerprintGenerator] hashes slices of that range so renaming, moving or re-tagging a file
 * does not change its fingerprint. [audioEndOffset] is null when the audio runs to end of file.
 */
data class AudioTags(
    val title: String? = null,
    val album: String? = null,
    val artists: List<String> = emptyList(),
    val albumArtists: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val year: Int? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val titleSort: String? = null,
    val artistSort: String? = null,
    val contentGroup: String? = null,
    val lyrics: String? = null,
    val hasArtwork: Boolean = false,
    val durationMs: Long = 0L,
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
    val bitRate: Int = 0,
    val fingerprint: String? = null,
    val format: String? = null,
    val audioStartOffset: Long = 0L,
    val audioEndOffset: Long? = null
)
