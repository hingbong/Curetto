package app.curetto.addons.mcpbridge.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.net.toUri
import app.curetto.addons.R
import app.curetto.addons.runtime.AddonHostPreferences
import app.curetto.addons.runtime.AddonLocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

data class IpcPing(val ok: Boolean, val appVersion: String, val missingSortKeyCount: Int? = null)

interface SortKeyIpcGateway {
    fun getMissingSortKeys(
        limit: Int = 50,
        offset: Int = 0,
        includeAlreadySorted: Boolean = false,
        includeExcluded: Boolean = false
    ): Result<String>

    fun searchTracks(query: String): Result<String>

    fun upsertSortKeys(itemsJson: String): Result<String>

    fun getPlaybackStats(
        startDate: String? = null,
        endDate: String? = null,
        startMs: Long? = null,
        endMs: Long? = null,
        topLimit: Int = 10,
        includeDaily: Boolean = false
    ): Result<String>
}

/** Client for the signature-protected Curetto sort-key ContentProvider. */
class CurettoIpcClient(context: Context) : SortKeyIpcGateway {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    fun ping(): Result<IpcPing> = runCatching {
        val localized = localizedContext()
        val response = call(METHOD_PING, null, null)
            ?: error(localized.getString(R.string.ipc_error_no_response))
        val ok = response.getBoolean("ok", false)
        if (!ok) error(localized.getString(R.string.ipc_error_not_ready))
        val missingCount = response.getInt("missingCount", -1)
        IpcPing(
            ok = true,
            appVersion = response.getString("appVersion") ?: "unknown",
            missingSortKeyCount = missingCount.takeIf { it >= 0 }
        )
    }

    override fun getMissingSortKeys(
        limit: Int,
        offset: Int,
        includeAlreadySorted: Boolean,
        includeExcluded: Boolean
    ): Result<String> = runCatching {
        val extras = Bundle().apply {
            putInt(EXTRA_LIMIT, limit)
            putInt(EXTRA_OFFSET, offset)
            putBoolean(EXTRA_INCLUDE_ALREADY_SORTED, includeAlreadySorted)
            putBoolean(EXTRA_INCLUDE_EXCLUDED, includeExcluded)
        }
        callJson(METHOD_GET_MISSING_SORT_KEYS, null, extras)
    }

    override fun searchTracks(query: String): Result<String> = runCatching {
        val extras = Bundle().apply { putString(EXTRA_QUERY, query) }
        callJson(METHOD_SEARCH_TRACKS, null, extras)
    }

    override fun upsertSortKeys(itemsJson: String): Result<String> = runCatching {
        callJson(METHOD_UPSERT_SORT_KEYS, itemsJson, null)
    }

    override fun getPlaybackStats(
        startDate: String?,
        endDate: String?,
        startMs: Long?,
        endMs: Long?,
        topLimit: Int,
        includeDaily: Boolean
    ): Result<String> = runCatching {
        val extras = Bundle().apply {
            if (startDate != null) putString(EXTRA_START_DATE, startDate)
            if (endDate != null) putString(EXTRA_END_DATE, endDate)
            if (startMs != null) putLong(EXTRA_START_MS, startMs)
            if (endMs != null) putLong(EXTRA_END_MS, endMs)
            putInt(EXTRA_TOP_LIMIT, topLimit)
            putBoolean(EXTRA_INCLUDE_DAILY, includeDaily)
        }
        callJson(METHOD_GET_PLAYBACK_STATS, null, extras)
    }

    private fun callJson(method: String, arg: String?, extras: Bundle?): String {
        val localized = localizedContext()
        val response = call(method, arg, extras)
            ?: error(
                localized.getString(
                    R.string.ipc_error_no_response_method,
                    method
                )
            )
        return response.getString(RESULT_KEY)
            ?: error(
                localized.getString(
                    R.string.ipc_error_empty_result,
                    method
                )
            )
    }

    private fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        resolver.call(CONTENT_URI.toUri(), method, arg, extras)

    private fun localizedContext(): Context {
        val localeTag = runBlocking(Dispatchers.IO) {
            AddonHostPreferences(appContext).currentHostLocaleTag()
        }
        return AddonLocaleHelper.localizedContext(appContext, localeTag)
    }

    companion object {
        const val TARGET_PACKAGE = "app.curetto.player"
        const val AUTHORITY = "app.curetto.player.sortkey"
        const val CONTENT_URI = "content://$AUTHORITY"
        private const val RESULT_KEY = "result"
        private const val METHOD_PING = "ping"
        private const val METHOD_GET_MISSING_SORT_KEYS = "get_missing_sort_keys"
        private const val METHOD_SEARCH_TRACKS = "search_tracks"
        private const val METHOD_UPSERT_SORT_KEYS = "upsert_sort_keys"
        private const val METHOD_GET_PLAYBACK_STATS = "get_playback_stats"
        private const val EXTRA_LIMIT = "limit"
        private const val EXTRA_OFFSET = "offset"
        private const val EXTRA_INCLUDE_ALREADY_SORTED = "includeAlreadySorted"
        private const val EXTRA_INCLUDE_EXCLUDED = "includeExcluded"
        private const val EXTRA_QUERY = "query"
        private const val EXTRA_START_DATE = "startDate"
        private const val EXTRA_END_DATE = "endDate"
        private const val EXTRA_START_MS = "startMs"
        private const val EXTRA_END_MS = "endMs"
        private const val EXTRA_TOP_LIMIT = "topLimit"
        private const val EXTRA_INCLUDE_DAILY = "includeDaily"

        fun isTargetInstalled(context: Context): Boolean = try {
            val packageManager = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(
                    TARGET_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                getLegacyPackageInfo(packageManager, TARGET_PACKAGE)
            }
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }

        @Suppress("DEPRECATION")
        private fun getLegacyPackageInfo(packageManager: PackageManager, packageName: String) =
            packageManager.getPackageInfo(packageName, 0)
    }
}
