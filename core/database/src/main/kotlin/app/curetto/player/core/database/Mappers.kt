package app.curetto.player.core.database

import app.curetto.player.core.database.dao.PlayEventStatsProjection
import app.curetto.player.core.database.dao.TrackLyricsOverviewRow
import app.curetto.player.core.database.dao.TrackPagedRow
import app.curetto.player.core.database.entity.FilterRuleEntity
import app.curetto.player.core.database.entity.PlayEventEntity
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.entity.TrackExternalLyricsEntity
import app.curetto.player.core.database.entity.TrackLyricsPreferenceEntity
import app.curetto.player.core.database.model.TrackSummaryProjection
import app.curetto.player.core.model.ExternalLyricsSummary
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.PagedTrackItem
import app.curetto.player.core.model.PlayEndReason
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackLyricsPreference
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

fun TrackLyricsOverviewRow.toSummary(): TrackSummary = TrackSummary(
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

fun TrackPagedRow.toPagedTrackItem(): PagedTrackItem = PagedTrackItem(
    track = TrackSummary(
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
    ),
    sectionHeader = sectionHeader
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
    matchType = parseRuleMatchType(matchType),
    targetField = parseRuleTargetField(targetField),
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
    artistsSnapshot = StringListConverter.decodeStringList(artistsSnapshotJson),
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
        StringListConverter.decodeStringList(artistsSnapshotJson)
    },
    startedAtMs = startedAtMs,
    hourOfDay = hourOfDay,
    listenedMs = listenedMs,
    trackDurationMs = 0L,
    isValidPlay = true,
    isHiRes = isHiRes
)

fun TrackLyricsPreferenceEntity.toDomain(): TrackLyricsPreference = TrackLyricsPreference(
    trackFingerprint = trackFingerprint,
    semanticKey = semanticKey,
    selectionMode = parseLyricsSelectionMode(selectionMode),
    selectedFileName = selectedFileName,
    offsetMs = offsetMs,
    updatedAtMs = updatedAtMs
)

fun TrackLyricsPreference.toEntity(): TrackLyricsPreferenceEntity = TrackLyricsPreferenceEntity(
    trackFingerprint = trackFingerprint,
    semanticKey = semanticKey,
    selectionMode = selectionMode.name,
    selectedFileName = selectedFileName,
    offsetMs = offsetMs,
    updatedAtMs = updatedAtMs
)

fun TrackExternalLyricsEntity.toSummary(): ExternalLyricsSummary = ExternalLyricsSummary(
    displayName = displayName,
    format = parseLyricsFileFormat(format),
    isTimed = isTimed
)

private fun parseRuleMatchType(value: String): RuleMatchType =
    RuleMatchType.entries.firstOrNull { it.name == value } ?: RuleMatchType.CONTAINS_IGNORE_CASE

private fun parseRuleTargetField(value: String): RuleTargetField =
    RuleTargetField.entries.firstOrNull { it.name == value } ?: RuleTargetField.TITLE_OR_FILENAME

private fun parsePlayEndReason(value: String): PlayEndReason =
    PlayEndReason.entries.firstOrNull { it.name == value } ?: PlayEndReason.UNKNOWN

private fun parseLyricsFileFormat(value: String): LyricsFileFormat =
    LyricsFileFormat.entries.firstOrNull { it.name == value } ?: LyricsFileFormat.LRC

private fun parseLyricsSelectionMode(value: String): LyricsSelectionMode =
    LyricsSelectionMode.entries.firstOrNull { it.name == value } ?: LyricsSelectionMode.AUTO
