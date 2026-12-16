package app.curetto.player.core.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.curetto.player.core.model.TrackSummary

private const val KEY_TRACK_FINGERPRINT = "app.curetto.player.extra.TRACK_FINGERPRINT"
private const val KEY_SEMANTIC_KEY = "app.curetto.player.extra.SEMANTIC_KEY"
private const val KEY_ALBUM_KEY = "app.curetto.player.extra.ALBUM_KEY"
private const val KEY_ARTISTS = "app.curetto.player.extra.ARTISTS"
private const val KEY_DURATION_MS = "app.curetto.player.extra.DURATION_MS"
private const val KEY_IS_HIRES = "app.curetto.player.extra.IS_HIRES"
private const val KEY_HAS_ARTWORK = "app.curetto.player.extra.HAS_ARTWORK"

internal fun TrackSummary.toMediaItem(): MediaItem {
    val extras = Bundle().apply {
        putString(KEY_TRACK_FINGERPRINT, trackFingerprint)
        putString(KEY_SEMANTIC_KEY, semanticKey)
        putString(KEY_ALBUM_KEY, albumKey)
        putStringArrayList(KEY_ARTISTS, ArrayList(artists))
        putLong(KEY_DURATION_MS, durationMs)
        putBoolean(KEY_IS_HIRES, isHiRes)
        putBoolean(KEY_HAS_ARTWORK, hasArtwork)
    }
    val artistText = artists
        .filter { it.isNotBlank() }
        .joinToString(", ")
        .takeIf { it.isNotEmpty() }
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artistText)
        .setAlbumTitle(albumName)
        .setDurationMs(durationMs)
        .setExtras(extras)
        .apply {
            if (hasArtwork && contentUri.isNotBlank()) {
                setArtworkUri(Uri.parse(contentUri))
            }
        }
        .build()
    return MediaItem.Builder()
        .setMediaId(fileId.toString())
        .setUri(contentUri)
        .setMediaMetadata(metadata)
        .build()
}

/**
 * Restores the minimal snapshot the playback tracker needs. Callers must only pass non-null
 * media items; every queue item created by this module carries the required extras, and items
 * from elsewhere fall back to their MediaMetadata fields.
 */
internal fun MediaItem.toPlaybackTrackSnapshot(): PlaybackTrackSnapshot {
    val metadata = mediaMetadata
    val extras = metadata.extras
    val fallbackTitle = metadata.title?.toString().orEmpty()
    val artists = extras?.getStringArrayList(KEY_ARTISTS)?.toList()
        ?: metadata.artist?.toString()?.takeIf { it.isNotBlank() }?.let { listOf(it) }.orEmpty()
    val extraDurationMs = extras?.getLong(KEY_DURATION_MS, -1L)?.takeIf { it >= 0L }
    return PlaybackTrackSnapshot(
        trackFingerprint = extras?.getString(KEY_TRACK_FINGERPRINT) ?: mediaId,
        semanticKey = extras?.getString(KEY_SEMANTIC_KEY) ?: mediaId,
        title = fallbackTitle,
        albumKey = extras?.getString(KEY_ALBUM_KEY).orEmpty(),
        albumName = metadata.albumTitle?.toString().orEmpty(),
        artists = artists,
        durationMs = extraDurationMs ?: metadata.durationMs ?: 0L,
        isHiRes = extras?.getBoolean(KEY_IS_HIRES, false) ?: false
    )
}

/**
 * Fallback reconstruction of a queue track from its [MediaItem]. It is only used when the
 * original [TrackSummary] is no longer known to this process; the fields used by the playback
 * queue (identity, titles, artwork key, duration and Hi-Res flag) are all preserved.
 */
internal fun MediaItem.toFallbackTrackSummary(): TrackSummary {
    val metadata = mediaMetadata
    val extras = metadata.extras
    val artists = extras?.getStringArrayList(KEY_ARTISTS)?.toList()
        ?: metadata.artist?.toString()?.takeIf { it.isNotBlank() }?.let { listOf(it) }.orEmpty()
    val extraDurationMs = extras?.getLong(KEY_DURATION_MS, -1L)?.takeIf { it >= 0L }
    return TrackSummary(
        fileId = mediaId.toLongOrNull() ?: -1L,
        trackFingerprint = extras?.getString(KEY_TRACK_FINGERPRINT).orEmpty(),
        semanticKey = extras?.getString(KEY_SEMANTIC_KEY).orEmpty(),
        contentUri = localConfiguration?.uri?.toString().orEmpty(),
        relativePath = "",
        fileName = "",
        title = metadata.title?.toString().orEmpty(),
        sortKey = "",
        artistSortKey = null,
        albumKey = extras?.getString(KEY_ALBUM_KEY).orEmpty(),
        albumName = metadata.albumTitle?.toString().orEmpty(),
        albumArtists = emptyList(),
        artists = artists,
        genres = emptyList(),
        year = null,
        trackNumber = null,
        discNumber = null,
        durationMs = extraDurationMs ?: metadata.durationMs ?: 0L,
        format = "",
        sampleRate = 0,
        bitRate = 0,
        bitDepth = 0,
        hasArtwork = extras?.getBoolean(KEY_HAS_ARTWORK, false) ?: (metadata.artworkUri != null),
        isHiRes = extras?.getBoolean(KEY_IS_HIRES, false) ?: false,
        dateAddedMs = 0L,
        isExcluded = false,
        isForceIncluded = false
    )
}
