package app.curetto.player.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import app.curetto.player.BuildConfig
import app.curetto.player.addon.AddonSignatureVerifier
import app.curetto.player.core.database.dao.PlayEventDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackSortKeyDao
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.entity.TrackSortKeyEntity
import app.curetto.player.core.database.toRecord
import app.curetto.player.core.database.toSummary
import app.curetto.player.core.model.JapaneseSortText
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.StatsPeriod
import app.curetto.player.core.stats.StatsCalculator
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Signature-protected ContentProvider used by Curetto Bridge and trusted companion add-ons to
 * read tracks that still need an AI/manual sort key and to write sort keys back.
 *
 * Hilt entry points are resolved lazily inside [call] on purpose: a ContentProvider's
 * `onCreate()` runs before `Application.onCreate()`, so Hilt's SingletonComponent is not ready
 * yet at that point.
 */
class SortKeyBridgeProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val appContext = context?.applicationContext ?: return null
        val callerUid = Binder.getCallingUid()
        if (!AddonSignatureVerifier(appContext).isTrustedCaller(callerUid)) {
            throw SecurityException("Caller is not signed with the Curetto host certificate")
        }
        val entryPoint = EntryPointAccessors.fromApplication(
            appContext,
            BridgeEntryPoint::class.java
        )
        return when (method) {
            METHOD_PING -> runBlocking(Dispatchers.IO) {
                Bundle().apply {
                    putBoolean(KEY_OK, true)
                    putString(KEY_APP_VERSION, BuildConfig.VERSION_NAME)
                    putInt(
                        KEY_MISSING_COUNT,
                        entryPoint.trackDao().countMissingVisibleSortKeys()
                    )
                }
            }
            METHOD_GET_MISSING_SORT_KEYS -> runBlocking(Dispatchers.IO) {
                resultBundle(getMissingSortKeys(entryPoint, extras))
            }
            METHOD_SEARCH_TRACKS -> runBlocking(Dispatchers.IO) {
                resultBundle(searchTracks(entryPoint, extras))
            }
            METHOD_UPSERT_SORT_KEYS -> runBlocking(Dispatchers.IO) {
                resultBundle(upsertSortKeys(entryPoint, arg))
            }
            METHOD_GET_PLAYBACK_STATS -> runBlocking(Dispatchers.IO) {
                resultBundle(getPlaybackStats(entryPoint, extras))
            }
            else -> null
        }
    }

    private suspend fun getMissingSortKeys(entryPoint: BridgeEntryPoint, extras: Bundle?): String {
        val requestedLimit = extras?.getInt(EXTRA_LIMIT, DEFAULT_LIMIT) ?: DEFAULT_LIMIT
        val limit = requestedLimit.coerceIn(1, MAX_LIMIT)
        val offset = (extras?.getInt(EXTRA_OFFSET, 0) ?: 0).coerceAtLeast(0)
        val includeAlreadySorted =
            extras?.getBoolean(EXTRA_INCLUDE_ALREADY_SORTED, false) ?: false
        val includeExcluded =
            extras?.getBoolean(EXTRA_INCLUDE_EXCLUDED, false) ?: false
        val trackDao = entryPoint.trackDao()
        val totalMissing = if (includeExcluded) {
            trackDao.countMissingSortKeys()
        } else {
            trackDao.countMissingVisibleSortKeys()
        }
        val tracks = when {
            includeAlreadySorted && includeExcluded -> trackDao.getAllTracksPaged(limit, offset)
            includeAlreadySorted -> trackDao.getVisibleTracksPaged(limit, offset)
            includeExcluded -> trackDao.getMissingSortKeyTracks(limit, offset)
            else -> trackDao.getMissingVisibleSortKeyTracks(limit, offset)
        }
        val totalCount = when {
            includeAlreadySorted && includeExcluded -> trackDao.countAllTracks()
            includeAlreadySorted -> trackDao.countVisibleTracks()
            else -> totalMissing
        }
        return buildJsonObject {
            put("totalMissing", totalMissing)
            put("totalCount", totalCount)
            put("hasMore", offset + tracks.size < totalCount)
            put("items", JsonArray(tracks.map { trackItemJson(it) }))
        }.toString()
    }

    private suspend fun searchTracks(entryPoint: BridgeEntryPoint, extras: Bundle?): String {
        val query = escapeLikeQuery(extras?.getString(EXTRA_QUERY).orEmpty())
        val tracks = entryPoint.trackDao().searchTracks(query, SEARCH_LIMIT)
        return JsonArray(tracks.map { trackItemJson(it) }).toString()
    }

    private fun escapeLikeQuery(query: String): String = query
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")

    private suspend fun upsertSortKeys(entryPoint: BridgeEntryPoint, arg: String?): String {
        val parsed = if (arg.isNullOrBlank()) {
            JsonArray(emptyList())
        } else {
            try {
                Json.parseToJsonElement(arg) as? JsonArray
                    ?: return errorJson("Expected JSON array payload")
            } catch (e: SerializationException) {
                return errorJson("Malformed JSON payload")
            } catch (e: IllegalArgumentException) {
                return errorJson("Invalid JSON payload")
            }
        }
        if (parsed.size > MAX_LIMIT) {
            return errorJson("Payload exceeds maximum batch size of $MAX_LIMIT")
        }
        val now = System.currentTimeMillis()
        val entries = parsed.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val fingerprint = obj.optionalString("trackFingerprint")?.trim().orEmpty()
            if (fingerprint.isEmpty()) return@mapNotNull null
            TrackSortKeyEntity(
                trackFingerprint = fingerprint,
                semanticKey = obj.optionalString("semanticKey")?.trim().orEmpty(),
                titleSortKey = JapaneseSortText.normalizeReadingKey(
                    obj.optionalString("titleSortKey")
                ),
                artistSortKey = JapaneseSortText.normalizeReadingKey(
                    obj.optionalString("artistSortKey")
                ),
                updatedAtMs = now
            )
        }
        val result = entryPoint.trackSortKeyDao().upsertAndSyncTracks(entries)
        return buildJsonObject {
            put("updatedCount", result.updatedCount)
            put("notFoundCount", result.notFoundCount)
        }.toString()
    }

    private suspend fun getPlaybackStats(entryPoint: BridgeEntryPoint, extras: Bundle?): String {
        val zoneId = ZoneId.systemDefault()
        return try {
            val range = resolveStatsRange(extras, zoneId)
            val requestedTopLimit = extras?.getInt(EXTRA_TOP_LIMIT, DEFAULT_TOP_LIMIT)
                ?: DEFAULT_TOP_LIMIT
            val topLimit = requestedTopLimit.coerceIn(1, MAX_TOP_LIMIT)
            val includeDaily = extras?.getBoolean(EXTRA_INCLUDE_DAILY, false) ?: false
            val artistsCache = HashMap<String, List<String>>()
            val events: List<PlayEventRecord> = entryPoint.playEventDao()
                .getValidStatsBetween(range.startMs, range.endMsExclusive)
                .map { projection -> projection.toRecord(artistsCache) }
            val currentTracks = entryPoint.trackDao().getAllTrackProjections()
                .map { projection -> projection.toSummary() }
            val report = StatsCalculator.calculate(
                period = StatsPeriod.Custom(range.startMs, range.endMsInclusive),
                events = events,
                currentTracks = currentTracks,
                generatedAtMs = System.currentTimeMillis(),
                topTracksLimit = topLimit,
                topArtistsLimit = topLimit,
                topAlbumsLimit = topLimit
            )
            val topTracks = buildJsonArray {
                report.topTracks.forEach { stat ->
                    add(
                        buildJsonObject {
                            put("trackFingerprint", stat.trackFingerprint)
                            put("semanticKey", stat.semanticKey)
                            put("title", stat.title)
                            put("artistDisplay", stat.artistDisplay)
                            put("albumName", stat.albumName)
                            put("validPlayCount", stat.validPlayCount)
                            put("totalListenedMs", stat.totalListenedMs)
                        }
                    )
                }
            }
            val topArtists = buildJsonArray {
                report.topArtists.forEach { stat ->
                    add(
                        buildJsonObject {
                            put("artistName", stat.artistName)
                            put("validPlayCount", stat.validPlayCount)
                            put("totalListenedMs", stat.totalListenedMs)
                        }
                    )
                }
            }
            val topAlbums = buildJsonArray {
                report.topAlbums.forEach { stat ->
                    add(
                        buildJsonObject {
                            put("albumKey", stat.albumKey)
                            put("albumName", stat.albumName)
                            put("artistDisplay", stat.artistDisplay)
                            put("distinctTracksPlayed", stat.distinctTracksPlayed)
                            put("validPlayCount", stat.validPlayCount)
                            put("totalListenedMs", stat.totalListenedMs)
                        }
                    )
                }
            }
            buildJsonObject {
                put("startMs", range.startMs)
                put("endMs", range.endMsInclusive)
                put("startDate", range.startDate.toString())
                put("endDate", range.endDate.toString())
                put("timeZone", zoneId.id)
                put("generatedAtMs", report.generatedAtMs)
                put("totalListenedMs", report.totalListenedMs)
                put("totalValidPlays", report.totalValidPlays)
                put("distinctTracksPlayed", report.distinctTracksPlayed)
                put("hiResPlayRatio", report.hiResPlayRatio)
                put("peakHourRangeLabel", report.peakHourRangeLabel)
                put("topTracks", topTracks)
                put("topArtists", topArtists)
                put("topAlbums", topAlbums)
                if (includeDaily) {
                    put("daily", dailyStatsJson(events, zoneId))
                }
            }.toString()
        } catch (e: DateTimeParseException) {
            statsErrorJson("Invalid date format: ${e.message ?: "expected YYYY-MM-DD"}")
        } catch (e: DateTimeException) {
            statsErrorJson("Invalid date range: ${e.message ?: "out of range"}")
        } catch (e: IllegalArgumentException) {
            statsErrorJson(e.message ?: "Invalid time range")
        } catch (e: Exception) {
            statsErrorJson(e.message ?: "Failed to compute playback stats")
        }
    }

    private fun resolveStatsRange(extras: Bundle?, zoneId: ZoneId): PlaybackStatsRange {
        val startDateText = extras?.getString(EXTRA_START_DATE)
        val endDateText = extras?.getString(EXTRA_END_DATE)
        if (startDateText != null || endDateText != null) {
            if (startDateText == null || endDateText == null) {
                throw IllegalArgumentException("Both startDate and endDate are required")
            }
            val startDate = LocalDate.parse(startDateText)
            val endDate = LocalDate.parse(endDateText)
            if (startDate.isAfter(endDate)) {
                throw IllegalArgumentException("startDate must not be after endDate")
            }
            val startMs = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
            val endMsExclusive = endDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            return PlaybackStatsRange(
                startMs = startMs,
                endMsInclusive = endMsExclusive - 1L,
                endMsExclusive = endMsExclusive,
                startDate = startDate,
                endDate = endDate
            )
        }
        val hasStartMs = extras?.containsKey(EXTRA_START_MS) == true
        val hasEndMs = extras?.containsKey(EXTRA_END_MS) == true
        if (!hasStartMs && !hasEndMs) {
            throw IllegalArgumentException("Requires startDate/endDate or startMs/endMs")
        }
        if (!hasStartMs || !hasEndMs) {
            throw IllegalArgumentException("Both startMs and endMs are required")
        }
        val startMs = extras?.getLong(EXTRA_START_MS) ?: 0L
        val endMs = extras?.getLong(EXTRA_END_MS) ?: 0L
        if (startMs > endMs) {
            throw IllegalArgumentException("startMs must not be greater than endMs")
        }
        val endMsExclusive = if (endMs == Long.MAX_VALUE) Long.MAX_VALUE else endMs + 1L
        return PlaybackStatsRange(
            startMs = startMs,
            endMsInclusive = endMs,
            endMsExclusive = endMsExclusive,
            startDate = Instant.ofEpochMilli(startMs).atZone(zoneId).toLocalDate(),
            endDate = Instant.ofEpochMilli(endMs).atZone(zoneId).toLocalDate()
        )
    }

    private fun dailyStatsJson(events: List<PlayEventRecord>, zoneId: ZoneId): JsonArray {
        val daily = HashMap<LocalDate, DailyPlayAggregate>()
        for (event in events) {
            if (!event.isValidPlay) continue
            val date = Instant.ofEpochMilli(event.startedAtMs).atZone(zoneId).toLocalDate()
            val aggregate = daily.getOrPut(date) { DailyPlayAggregate() }
            aggregate.validPlayCount += 1
            aggregate.totalListenedMs += event.listenedMs
        }
        val sortedEntries = daily.entries.sortedBy { entry -> entry.key.toEpochDay() }
        return buildJsonArray {
            sortedEntries.forEach { (date, aggregate) ->
                add(
                    buildJsonObject {
                        put("date", date.toString())
                        put("validPlayCount", aggregate.validPlayCount)
                        put("totalListenedMs", aggregate.totalListenedMs)
                    }
                )
            }
        }
    }

    private fun statsErrorJson(message: String): String = buildJsonObject {
        put("error", message)
    }.toString()

    private fun errorJson(message: String): String = buildJsonObject {
        put("updatedCount", 0)
        put("notFoundCount", 0)
        put("error", message)
    }.toString()

    private fun trackItemJson(track: TrackEntity): JsonObject = buildJsonObject {
        put("trackFingerprint", track.trackFingerprint)
        put("semanticKey", track.semanticKey)
        put("title", track.title)
        put("artists", JsonArray(track.artists.map { JsonPrimitive(it) }))
        put("album", track.albumName)
        put("currentSortKey", track.sortKey?.let { JsonPrimitive(it) } ?: JsonNull)
        put("fileName", track.fileName)
        put("currentArtistSortKey", track.artistSortKey?.let { JsonPrimitive(it) } ?: JsonNull)
        put("isExcluded", track.isExcluded)
    }

    private fun resultBundle(json: String): Bundle = Bundle().apply {
        putString(RESULT_KEY, json)
    }

    private fun JsonObject.optionalString(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull
    }

    private data class PlaybackStatsRange(
        val startMs: Long,
        val endMsInclusive: Long,
        val endMsExclusive: Long,
        val startDate: LocalDate,
        val endDate: LocalDate
    )

    private class DailyPlayAggregate(var validPlayCount: Int = 0, var totalListenedMs: Long = 0L)

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        const val AUTHORITY = "app.curetto.player.sortkey"
        const val RESULT_KEY = "result"
        const val METHOD_PING = "ping"
        const val METHOD_GET_MISSING_SORT_KEYS = "get_missing_sort_keys"
        const val METHOD_SEARCH_TRACKS = "search_tracks"
        const val METHOD_UPSERT_SORT_KEYS = "upsert_sort_keys"
        const val METHOD_GET_PLAYBACK_STATS = "get_playback_stats"
        const val EXTRA_LIMIT = "limit"
        const val EXTRA_OFFSET = "offset"
        const val EXTRA_INCLUDE_ALREADY_SORTED = "includeAlreadySorted"
        const val EXTRA_INCLUDE_EXCLUDED = "includeExcluded"
        const val EXTRA_QUERY = "query"
        const val EXTRA_START_DATE = "startDate"
        const val EXTRA_END_DATE = "endDate"
        const val EXTRA_START_MS = "startMs"
        const val EXTRA_END_MS = "endMs"
        const val EXTRA_TOP_LIMIT = "topLimit"
        const val EXTRA_INCLUDE_DAILY = "includeDaily"
        private const val KEY_OK = "ok"
        private const val KEY_APP_VERSION = "appVersion"
        private const val KEY_MISSING_COUNT = "missingCount"
        private const val DEFAULT_LIMIT = 50
        private const val MAX_LIMIT = 200
        private const val SEARCH_LIMIT = 30
        private const val DEFAULT_TOP_LIMIT = 10
        private const val MAX_TOP_LIMIT = 50
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BridgeEntryPoint {
    fun trackDao(): TrackDao

    fun trackSortKeyDao(): TrackSortKeyDao

    fun playEventDao(): PlayEventDao
}
