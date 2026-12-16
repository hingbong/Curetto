package app.curetto.player.core.playback

/**
 * Immutable snapshot of the track currently loaded into the playback engine.
 *
 * The playback service reconstructs this from [androidx.media3.common.MediaItem] metadata, so
 * it never needs database access or the original [app.curetto.player.core.model.TrackSummary]
 * while a session is active.
 */
data class PlaybackTrackSnapshot(
    val trackFingerprint: String,
    val semanticKey: String,
    val title: String,
    val albumKey: String,
    val albumName: String,
    val artists: List<String>,
    val durationMs: Long,
    val isHiRes: Boolean
)
