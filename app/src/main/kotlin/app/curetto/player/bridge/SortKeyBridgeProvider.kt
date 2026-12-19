package app.curetto.player.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import app.curetto.player.BuildConfig
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackSortKeyDao
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.entity.TrackSortKeyEntity
import app.curetto.player.core.model.JapaneseSortText
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Signature-protected ContentProvider used by Curetto Bridge to read tracks that still need an
 * AI/manual sort key and to write sort keys back.
 *
 * Hilt entry points are resolved lazily inside [call] on purpose: a ContentProvider's
 * `onCreate()` runs before `Application.onCreate()`, so Hilt's SingletonComponent is not ready
 * yet at that point.
 */
class SortKeyBridgeProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val appContext = context?.applicationContext ?: return null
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
        const val EXTRA_LIMIT = "limit"
        const val EXTRA_OFFSET = "offset"
        const val EXTRA_INCLUDE_ALREADY_SORTED = "includeAlreadySorted"
        const val EXTRA_INCLUDE_EXCLUDED = "includeExcluded"
        const val EXTRA_QUERY = "query"
        private const val KEY_OK = "ok"
        private const val KEY_APP_VERSION = "appVersion"
        private const val KEY_MISSING_COUNT = "missingCount"
        private const val DEFAULT_LIMIT = 50
        private const val MAX_LIMIT = 200
        private const val SEARCH_LIMIT = 30
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BridgeEntryPoint {
    fun trackDao(): TrackDao

    fun trackSortKeyDao(): TrackSortKeyDao
}
