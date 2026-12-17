package app.curetto.player.core.database

import app.curetto.player.core.database.dao.PlayEventStatsProjection
import app.curetto.player.core.database.entity.FilterRuleEntity
import app.curetto.player.core.database.entity.PlayEventEntity
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.model.TrackSummaryProjection
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.PlayEndReason
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackSummary
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

private val stringListSerializer = ListSerializer(String.serializer())

fun TrackSummaryProjection.toSummary(): TrackSummary = TrackSummary(
    fileId = fileId,
    trackFingerprint = trackFingerprint,
    semanticKey = semanticKey,
    contentUri = contentUri,
    relativePath = relativePath,
    fileName = fileName,
    title = title,
    sortKey = sortKey,
    artistSortKey = artistSortKey,
    albumKey = albumKey,
    albumName = albumName,
    albumArtists = albumArtists,
    artists = artists,
    genres = genres,
    year = year,
    trackNumber = trackNumber,
    discNumber = discNumber,
    durationMs = durationMs,
    format = format,
    sampleRate = sampleRate,
    bitRate = bitRate,
    bitDepth = bitDepth,
    hasArtwork = hasArtwork,
    isHiRes = isHiRes,
    dateAddedMs = dateAddedMs,
    isExcluded = isExcluded,
    isForceIncluded = isForceIncluded
)

fun TrackEntity.toSummary(): TrackSummary = TrackSummary(
    fileId = fileId,
    trackFingerprint = trackFingerprint,
    semanticKey = semanticKey,
    contentUri = contentUri,
    relativePath = relativePath,
    fileName = fileName,
    title = title,
    sortKey = sortKey,
    artistSortKey = artistSortKey,
    albumKey = albumKey,
    albumName = albumName,
    albumArtists = albumArtists,
    artists = artists,
    genres = genres,
    year = year,
    trackNumber = trackNumber,
    discNumber = discNumber,
    durationMs = durationMs,
    format = format,
    sampleRate = sampleRate,
    bitRate = bitRate,
    bitDepth = bitDepth,
    hasArtwork = hasArtwork,
    isHiRes = isHiRes,
    dateAddedMs = dateAddedMs,
    isExcluded = isExcluded,
    isForceIncluded = isForceIncluded
)

fun TrackEntity.toDetail(): TrackDetail = TrackDetail(
    summary = toSummary(),
    sizeBytes = sizeBytes,
    embeddedLyrics = embeddedLyrics,
    externalLrcUri = externalLrcUri,
    excludedByRuleId = excludedByRuleId
)

fun FilterRuleEntity.toDomain(): FilterRule = FilterRule(
    id = id,
    name = name,
    pattern = pattern,
    matchType = RuleMatchType.valueOf(matchType),
    targetField = RuleTargetField.valueOf(targetField),
    maxDurationSec = maxDurationSec,
    isEnabled = isEnabled,
    isPreset = isPreset
)

fun FilterRule.toEntity(): FilterRuleEntity = FilterRuleEntity(
    id = id,
    name = name,
    pattern = pattern,
    matchType = matchType.name,
    targetField = targetField.name,
    maxDurationSec = maxDurationSec,
    isEnabled = isEnabled,
    isPreset = isPreset
)

fun PlayEventEntity.toRecord(): PlayEventRecord = PlayEventRecord(
    eventUuid = eventUuid,
    trackFingerprint = trackFingerprint,
    semanticKey = semanticKey,
    titleSnapshot = titleSnapshot,
    albumKeySnapshot = albumKeySnapshot,
    albumNameSnapshot = albumNameSnapshot,
    artistsSnapshot = Json.decodeFromString(stringListSerializer, artistsSnapshotJson),
    startedAtMs = startedAtMs,
    hourOfDay = hourOfDay,
    listenedMs = listenedMs,
    trackDurationMs = trackDurationMs,
    isValidPlay = isValidPlay,
    isHiRes = isHiRes,
    isManualSelection = isManualSelection,
    endReason = parsePlayEndReason(endReason)
)

fun PlayEventRecord.toEntity(): PlayEventEntity = PlayEventEntity(
    eventUuid = eventUuid,
    trackFingerprint = trackFingerprint,
    semanticKey = semanticKey,
    titleSnapshot = titleSnapshot,
    albumKeySnapshot = albumKeySnapshot,
    albumNameSnapshot = albumNameSnapshot,
    artistsSnapshotJson = Json.encodeToString(stringListSerializer, artistsSnapshot),
    startedAtMs = startedAtMs,
    hourOfDay = hourOfDay,
    listenedMs = listenedMs,
    trackDurationMs = trackDurationMs,
    isValidPlay = isValidPlay,
    isHiRes = isHiRes,
    isManualSelection = isManualSelection,
    endReason = endReason.name
)

fun PlayEventStatsProjection.toRecord(
    artistsCache: MutableMap<String, List<String>>
): PlayEventRecord = PlayEventRecord(
    eventUuid = "",
    trackFingerprint = trackFingerprint,
    semanticKey = semanticKey,
    titleSnapshot = titleSnapshot,
    albumKeySnapshot = albumKeySnapshot,
    albumNameSnapshot = albumNameSnapshot,
    artistsSnapshot = artistsCache.getOrPut(artistsSnapshotJson) {
        Json.decodeFromString(stringListSerializer, artistsSnapshotJson)
    },
    startedAtMs = startedAtMs,
    hourOfDay = hourOfDay,
    listenedMs = listenedMs,
    trackDurationMs = 0L,
    isValidPlay = true,
    isHiRes = isHiRes
)

private fun parsePlayEndReason(value: String): PlayEndReason =
    PlayEndReason.entries.firstOrNull { it.name == value } ?: PlayEndReason.UNKNOWN
