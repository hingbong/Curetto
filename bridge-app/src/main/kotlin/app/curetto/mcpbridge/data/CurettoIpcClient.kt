package app.curetto.mcpbridge.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle

data class IpcPing(val ok: Boolean, val appVersion: String)

/** Client for the signature-protected Curetto sort-key ContentProvider. */
class CurettoIpcClient(context: Context) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    fun ping(): Result<IpcPing> = runCatching {
        val response = call(METHOD_PING, null, null)
            ?: error("Curetto 主应用未响应")
        val ok = response.getBoolean("ok", false)
        if (!ok) error("Curetto 主应用未就绪")
        IpcPing(
            ok = true,
            appVersion = response.getString("appVersion") ?: "unknown"
        )
    }

    fun getMissingSortKeys(
        limit: Int = 50,
        offset: Int = 0,
        includeAlreadySorted: Boolean = false
    ): Result<String> = runCatching {
        val extras = Bundle().apply {
            putInt(EXTRA_LIMIT, limit)
            putInt(EXTRA_OFFSET, offset)
            putBoolean(EXTRA_INCLUDE_ALREADY_SORTED, includeAlreadySorted)
        }
        callJson(METHOD_GET_MISSING_SORT_KEYS, null, extras)
    }

    fun searchTracks(query: String): Result<String> = runCatching {
        val extras = Bundle().apply { putString(EXTRA_QUERY, query) }
        callJson(METHOD_SEARCH_TRACKS, null, extras)
    }

    fun upsertSortKeys(itemsJson: String): Result<String> = runCatching {
        callJson(METHOD_UPSERT_SORT_KEYS, itemsJson, null)
    }

    private fun callJson(method: String, arg: String?, extras: Bundle?): String {
        val response = call(method, arg, extras)
            ?: error("Curetto 主应用未响应 $method")
        return response.getString(RESULT_KEY)
            ?: error("Curetto 主应用返回为空（$method）")
    }

    private fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        resolver.call(Uri.parse(CONTENT_URI), method, arg, extras)

    companion object {
        const val TARGET_PACKAGE = "app.curetto.player"
        const val AUTHORITY = "app.curetto.player.sortkey"
        const val CONTENT_URI = "content://$AUTHORITY"
        private const val RESULT_KEY = "result"
        private const val METHOD_PING = "ping"
        private const val METHOD_GET_MISSING_SORT_KEYS = "get_missing_sort_keys"
        private const val METHOD_SEARCH_TRACKS = "search_tracks"
        private const val METHOD_UPSERT_SORT_KEYS = "upsert_sort_keys"
        private const val EXTRA_LIMIT = "limit"
        private const val EXTRA_OFFSET = "offset"
        private const val EXTRA_INCLUDE_ALREADY_SORTED = "includeAlreadySorted"
        private const val EXTRA_QUERY = "query"

        @Suppress("DEPRECATION")
        fun isTargetInstalled(context: Context): Boolean = try {
            context.packageManager.getPackageInfo(TARGET_PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
}
