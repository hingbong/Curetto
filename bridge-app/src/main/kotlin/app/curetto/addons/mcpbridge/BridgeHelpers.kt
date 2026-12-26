package app.curetto.addons.mcpbridge

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import app.curetto.addons.R
import app.curetto.addons.mcpbridge.data.CurettoIpcClient
import app.curetto.addons.mcpbridge.data.IpcPing
import app.curetto.addons.runtime.AddonLocaleHelper
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal suspend fun checkHealth(context: Context, localeTag: String? = null): BridgeHealth =
    withContext(Dispatchers.IO) {
        val localizedContext = AddonLocaleHelper.localizedContext(context, localeTag)
        if (!CurettoIpcClient.isTargetInstalled(context)) {
            return@withContext BridgeHealth.Error(
                localizedContext.getString(
                    R.string.health_error_target_missing,
                    CurettoIpcClient.TARGET_PACKAGE
                )
            )
        }
        CurettoIpcClient(context).ping().fold(
            onSuccess = { ping: IpcPing ->
                if (ping.ok) {
                    BridgeHealth.Ok(ping.appVersion, ping.missingSortKeyCount)
                } else {
                    BridgeHealth.Error(
                        localizedContext.getString(R.string.health_error_not_ready)
                    )
                }
            },
            onFailure = { error: Throwable ->
                BridgeHealth.Error(
                    localizedContext.getString(
                        R.string.health_error_signature,
                        error.message ?: error.javaClass.simpleName
                    )
                )
            }
        )
    }

internal fun buildOpenMinisConfig(port: Int, token: String): String = buildJsonObject {
    put(
        "mcpServers",
        buildJsonObject {
            put(
                "curetto",
                buildJsonObject {
                    put("url", "http://127.0.0.1:$port/mcp")
                    put(
                        "headers",
                        buildJsonObject {
                            put("Authorization", "Bearer $token")
                        }
                    )
                }
            )
        }
    )
}.toString()

internal fun buildSortKeyPrompt(): String = listOf(
    "Connect to the local Curetto Bridge MCP server using the configured URL and Bearer token.",
    "1. Call get_missing_sort_keys page by page until all missing tracks are processed " +
        "(check totalMissing and hasMore).",
    "2. For Japanese titles or artists containing Kanji, provide accurate official " +
        "full-width Katakana readings, including anime/game ateji " +
        "(e.g., 「涙×」 -> 「ナミダジャナイ」).",
    "3. Skip pure English titles and titles that already consist only of kana/Latin characters.",
    "4. Submit updates in batches using upsert_sort_keys with trackFingerprint and " +
        "titleSortKey and/or artistSortKey. Never fabricate trackFingerprint.",
    "5. Continue paging until no missing sort keys remain."
).joinToString("\n")

internal fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val powerManager = context.getSystemService(PowerManager::class.java) ?: return false
    return powerManager.isIgnoringBatteryOptimizations(context.packageName)
}

internal fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
    ) == PackageManager.PERMISSION_GRANTED
}

internal fun formatCountdown(remainingMs: Long): String {
    val totalSeconds = (remainingMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
}

private val LOG_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

internal fun formatTime(timestampMs: Long): String = Instant.ofEpochMilli(timestampMs)
    .atZone(ZoneId.systemDefault())
    .format(LOG_TIME_FORMATTER)

internal sealed interface BridgeHealth {
    data object Checking : BridgeHealth

    data class Ok(val version: String, val missingSortKeyCount: Int?) : BridgeHealth

    data class Error(val message: String) : BridgeHealth
}

internal const val PORT_MIN = 1024

internal const val PORT_MAX = 65535
