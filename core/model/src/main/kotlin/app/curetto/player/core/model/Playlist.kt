package app.curetto.player.core.model

data class PlaylistSummary(
    val id: Long,
    val playlistUuid: String,
    val name: String,
    val trackCount: Int,
    val artworkUri: String?,
    val updatedAtMs: Long
)

data class PlaylistEntry(
    val position: Int,
    val trackFingerprint: String,
    val semanticKey: String,
    val titleSnapshot: String,
    val artistSnapshot: String,
    /** Null when the local file is missing; the UI shows the entry greyed out. */
    val resolvedTrack: TrackSummary?
)
