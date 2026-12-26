package app.curetto.addons.mcpbridge.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.os.LocaleListCompat
import app.curetto.addons.R
import app.curetto.addons.mcpbridge.data.CurettoIpcClient
import app.curetto.addons.mcpbridge.data.IpcPing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal suspend fun checkHealth(context: Context): BridgeHealth = withContext(Dispatchers.IO) {
    val localizedContext = ContextCompat.getContextForLanguage(context)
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

internal fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    val message = ContextCompat.getContextForLanguage(context)
        .getString(R.string.copied_toast, label)
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

internal fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val powerManager = context.getSystemService(PowerManager::class.java) ?: return false
    return powerManager.isIgnoringBatteryOptimizations(context.packageName)
}

internal fun openBatterySettings(context: Context) {
    val detailsIntent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        "package:${context.packageName}".toUri()
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val opened = runCatching { context.startActivity(detailsIntent) }.isSuccess ||
        runCatching { context.startActivity(listIntent) }.isSuccess
    if (!opened) {
        val message = ContextCompat.getContextForLanguage(context)
            .getString(R.string.battery_settings_error_toast)
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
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

internal fun currentLanguageOption(): AppLanguageOption {
    val locales = AppCompatDelegate.getApplicationLocales()
    if (locales.isEmpty) return AppLanguageOption.SYSTEM
    val language = locales[0]?.language.orEmpty()
    return if (language.startsWith("zh")) {
        AppLanguageOption.CHINESE
    } else {
        AppLanguageOption.ENGLISH
    }
}

internal fun applyLanguageOption(option: AppLanguageOption) {
    val locales = when (option) {
        AppLanguageOption.SYSTEM -> LocaleListCompat.getEmptyLocaleList()
        AppLanguageOption.ENGLISH -> LocaleListCompat.forLanguageTags("en")
        AppLanguageOption.CHINESE -> LocaleListCompat.forLanguageTags("zh-CN")
    }
    AppCompatDelegate.setApplicationLocales(locales)
}

internal enum class AppLanguageOption {
    SYSTEM,
    ENGLISH,
    CHINESE
}

internal sealed interface BridgeHealth {
    data object Checking : BridgeHealth

    data class Ok(val version: String, val missingSortKeyCount: Int?) : BridgeHealth

    data class Error(val message: String) : BridgeHealth
}

internal const val PORT_MIN = 1024

internal const val PORT_MAX = 65535
