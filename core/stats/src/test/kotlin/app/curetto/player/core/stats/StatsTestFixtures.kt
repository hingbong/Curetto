package app.curetto.player.core.stats

import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.TrackSummary

internal fun buildTrack(
    fileId: Long = 1L,
    fingerprint: String = "fp-$fileId",
    semanticKey: String = "sem-$fileId",
    title: String = "Title $fileId",
    albumKey: String = "album-$fileId",
    albumName: String = "Album $fileId",
    artists: List<String> = listOf("Artist $fileId"),
    albumArtists: List<String> = artists,
    hasArtwork: Boolean = false,
    isHiRes: Boolean = true,
    contentUri: String = "content://media/audio/$fileId"
): TrackSummary = TrackSummary(
    fileId = fileId,
    trackFingerprint = fingerprint,
    semanticKey = semanticKey,
    contentUri = contentUri,
    relativePath = "Music/sync/",
    fileName = "track$fileId.flac",
    title = title,
    sortKey = title,
    albumKey = albumKey,
    albumName = albumName,
    albumArtists = albumArtists,
    artists = artists,
    genres = emptyList(),
    year = null,
    trackNumber = null,
    discNumber = null,
    durationMs = 180_000L,
    format = "FLAC",
    sampleRate = 48_000,
    bitRate = 1_000_000,
    bitDepth = 24,
    hasArtwork = hasArtwork,
    isHiRes = isHiRes,
    dateAddedMs = 0L,
    isExcluded = false,
    isForceIncluded = false
)

internal fun buildEvent(
    fingerprint: String,
    startedAtMs: Long = 1_000L,
    uuid: String = "event-$fingerprint-$startedAtMs",
    semanticKey: String = "sem-" + fingerprint.removePrefix("fp-"),
    titleSnapshot: String = "Title $fingerprint",
    albumKeySnapshot: String = "album-1",
    albumNameSnapshot: String = "Album 1",
    artistsSnapshot: List<String> = listOf("Artist 1"),
    hourOfDay: Int = 12,
    listenedMs: Long = 30_000L,
    trackDurationMs: Long = 180_000L,
    isValidPlay: Boolean = true,
    isHiRes: Boolean = true
): PlayEventRecord = PlayEventRecord(
    eventUuid = uuid,
    trackFingerprint = fingerprint,
    semanticKey = semanticKey,
    titleSnapshot = titleSnapshot,
    albumKeySnapshot = albumKeySnapshot,
    albumNameSnapshot = albumNameSnapshot,
    artistsSnapshot = artistsSnapshot,
    startedAtMs = startedAtMs,
    hourOfDay = hourOfDay,
    listenedMs = listenedMs,
    trackDurationMs = trackDurationMs,
    isValidPlay = isValidPlay,
    isHiRes = isHiRes
)
