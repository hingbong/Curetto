package app.curetto.mcpbridge.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.mcpbridge.BuildConfig
import app.curetto.mcpbridge.R
import app.curetto.mcpbridge.data.BridgeLogEntry
import app.curetto.mcpbridge.data.BridgePreferences
import app.curetto.mcpbridge.data.CurettoIpcClient
import app.curetto.mcpbridge.data.IpcPing
import app.curetto.mcpbridge.data.McpLogBus
import app.curetto.mcpbridge.service.BridgeMcpService
import app.curetto.mcpbridge.service.BridgeRuntime
import app.curetto.mcpbridge.service.BridgeServiceState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
fun BridgeScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val mcpUrlLabel = stringResource(R.string.clipboard_label_mcp_url)
    val bearerTokenLabel = stringResource(R.string.clipboard_label_bearer_token)
    val configLabel = stringResource(R.string.clipboard_label_config)
    val promptLabel = stringResource(R.string.clipboard_label_prompt)
    val preferences = remember(context) { BridgePreferences(context) }
    val port by preferences.port.collectAsStateWithLifecycle(
        initialValue = BridgePreferences.DEFAULT_PORT
    )
    val token by preferences.bearerToken.collectAsStateWithLifecycle(initialValue = "")
    val idleTimeoutMinutes by preferences.idleTimeoutMinutes.collectAsStateWithLifecycle(
        initialValue = BridgePreferences.DEFAULT_IDLE_TIMEOUT_MINUTES
    )
    val serviceState by BridgeRuntime.state.collectAsStateWithLifecycle()
    val logs by McpLogBus.entries.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var health by remember { mutableStateOf<BridgeHealth>(BridgeHealth.Checking) }
    var healthRefresh by remember { mutableIntStateOf(0) }
    var ignoringBatteryOptimization by remember {
        mutableStateOf(isIgnoringBatteryOptimizations(context))
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        BridgeMcpService.start(context)
        healthRefresh++
    }

    val startService: () -> Unit = {
        val needsNotificationPermission =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
        if (needsNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            BridgeMcpService.start(context)
            healthRefresh++
        }
    }
    val stopService: () -> Unit = { BridgeMcpService.stop(context) }
    val resetToken: () -> Unit = {
        scope.launch {
            preferences.resetBearerToken()
            if (serviceState.isRunning) {
                BridgeMcpService.stop(context)
            }
            Toast.makeText(
                context,
                ContextCompat.getContextForLanguage(context)
                    .getString(R.string.token_reset_toast),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    LaunchedEffect(preferences) {
        preferences.ensureBearerToken()
    }
    LaunchedEffect(healthRefresh) {
        health = BridgeHealth.Checking
        health = checkHealth(context)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        ignoringBatteryOptimization = isIgnoringBatteryOptimizations(context)
        healthRefresh++
    }
    LaunchedEffect(serviceState.isRunning) {
        if (serviceState.isRunning) healthRefresh++
    }

    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = stringResource(R.string.bridge_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item {
                LanguageCard(
                    selected = currentLanguageOption(),
                    onSelect = { option -> applyLanguageOption(option) }
                )
            }
            item {
                HealthCard(
                    health = health,
                    ignoringBatteryOptimization = ignoringBatteryOptimization,
                    onRefresh = { healthRefresh++ },
                    onOpenBatterySettings = { openBatterySettings(context) }
                )
            }
            item {
                ServiceCard(
                    state = serviceState,
                    port = port,
                    idleTimeoutMinutes = idleTimeoutMinutes,
                    onStart = startService,
                    onStop = stopService,
                    onChangePort = { newPort ->
                        scope.launch { preferences.setPort(newPort) }
                    },
                    onChangeIdleTimeout = { minutes ->
                        scope.launch { preferences.setIdleTimeoutMinutes(minutes) }
                    }
                )
            }
            item {
                OpenMinisCard(
                    port = port,
                    token = token,
                    onCopyUrl = {
                        copyToClipboard(context, mcpUrlLabel, "http://127.0.0.1:$port/mcp")
                    },
                    onCopyToken = {
                        copyToClipboard(context, bearerTokenLabel, token)
                    },
                    onResetToken = resetToken,
                    onCopyConfig = {
                        copyToClipboard(
                            context,
                            configLabel,
                            buildOpenMinisConfig(port, token)
                        )
                    },
                    onCopyPrompt = {
                        copyToClipboard(
                            context,
                            promptLabel,
                            buildSortKeyPrompt()
                        )
                    }
                )
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.logs_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    if (logs.isNotEmpty()) {
                        TextButton(onClick = { McpLogBus.clear() }) {
                            Text(stringResource(R.string.logs_clear))
                        }
                    }
                }
            }
            if (logs.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.logs_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(items = logs, key = { entry -> entry.id }) { entry ->
                    LogRow(entry)
                }
            }
            item { BuildInfoFooter() }
        }
    }
}

@Composable
private fun BuildInfoFooter() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = stringResource(
                R.string.bridge_build_commit,
                BuildConfig.GIT_SHORT_HASH
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = stringResource(
                R.string.bridge_build_commit_time,
                BuildConfig.GIT_COMMIT_TIME
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = stringResource(
                R.string.bridge_build_time,
                BuildConfig.BUILD_TIME
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun HealthCard(
    health: BridgeHealth,
    ignoringBatteryOptimization: Boolean,
    onRefresh: () -> Unit,
    onOpenBatterySettings: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.health_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onRefresh) {
                    Text(stringResource(R.string.health_refresh))
                }
            }
            when (health) {
                BridgeHealth.Checking -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = stringResource(R.string.health_checking),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                is BridgeHealth.Ok -> {
                    Text(
                        text = stringResource(R.string.health_ok, health.version),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    health.missingSortKeyCount?.let { count ->
                        val ready = count == 0
                        Text(
                            text = if (ready) {
                                stringResource(R.string.health_sort_keys_ready)
                            } else {
                                stringResource(R.string.health_sort_keys_missing, count)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ready) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            }
                        )
                    }
                }
                is BridgeHealth.Error -> {
                    Text(
                        text = health.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            if (ignoringBatteryOptimization) {
                Text(
                    text = stringResource(R.string.battery_unrestricted),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Text(
                    text = stringResource(R.string.battery_optimized),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                OutlinedButton(onClick = onOpenBatterySettings) {
                    Text(stringResource(R.string.battery_disable_button))
                }
                Text(
                    text = stringResource(R.string.battery_associated_launch_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ServiceCard(
    state: BridgeServiceState,
    port: Int,
    idleTimeoutMinutes: Int,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onChangePort: (Int) -> Unit,
    onChangeIdleTimeout: (Int) -> Unit
) {
    var showPortDialog by remember { mutableStateOf(false) }
    var portInput by remember { mutableStateOf("") }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.service_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = if (state.isRunning) {
                    stringResource(R.string.service_running, state.port)
                } else {
                    stringResource(R.string.service_stopped)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.isRunning) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            if (state.isRunning) {
                Text(
                    text = stringResource(
                        R.string.service_idle_countdown,
                        formatCountdown(state.remainingMs)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            state.error?.let { message ->
                Text(
                    text = stringResource(R.string.service_start_failure, message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Button(
                onClick = if (state.isRunning) onStop else onStart,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (state.isRunning) {
                        stringResource(R.string.service_stop_button)
                    } else {
                        stringResource(R.string.service_start_button)
                    }
                )
            }
            OutlinedButton(
                onClick = {
                    portInput = port.toString()
                    showPortDialog = true
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isRunning
            ) {
                Text(stringResource(R.string.service_edit_port))
            }
            Text(
                text = stringResource(R.string.service_idle_timeout_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BridgePreferences.IDLE_TIMEOUT_OPTIONS.forEach { minutes ->
                    FilterChip(
                        selected = idleTimeoutMinutes == minutes,
                        onClick = { onChangeIdleTimeout(minutes) },
                        label = { Text(stringResource(R.string.service_idle_minutes, minutes)) },
                        enabled = !state.isRunning
                    )
                }
            }
            Text(
                text = stringResource(
                    R.string.service_description,
                    if (state.isRunning) state.port else port,
                    idleTimeoutMinutes
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (showPortDialog) {
        val parsedPort = portInput.toIntOrNull()
        val validPort = parsedPort != null && parsedPort in PORT_MIN..PORT_MAX
        val showPortError = portInput.isNotEmpty() && !validPort
        AlertDialog(
            onDismissRequest = { showPortDialog = false },
            title = { Text(stringResource(R.string.port_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.port_dialog_range),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { input ->
                            portInput = input.filter { char -> char.isDigit() }
                        },
                        label = { Text(stringResource(R.string.port_dialog_label)) },
                        singleLine = true,
                        isError = showPortError
                    )
                    if (showPortError) {
                        Text(
                            text = stringResource(R.string.port_dialog_error),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (parsedPort != null) {
                            onChangePort(parsedPort)
                            showPortDialog = false
                        }
                    },
                    enabled = validPort
                ) {
                    Text(stringResource(R.string.port_dialog_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPortDialog = false }) {
                    Text(stringResource(R.string.port_dialog_cancel))
                }
            }
        )
    }
}

@Composable
private fun OpenMinisCard(
    port: Int,
    token: String,
    onCopyUrl: () -> Unit,
    onCopyToken: () -> Unit,
    onResetToken: () -> Unit,
    onCopyConfig: () -> Unit,
    onCopyPrompt: () -> Unit
) {
    val generatingLabel = stringResource(R.string.token_generating)
    val tokenLabel = token.ifEmpty { generatingLabel }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.open_minis_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(
                    R.string.open_minis_config_text,
                    port,
                    tokenLabel
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = onCopyUrl, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.open_minis_copy_url))
                }
                OutlinedButton(
                    onClick = onCopyToken,
                    modifier = Modifier.weight(1f),
                    enabled = token.isNotEmpty()
                ) {
                    Text(stringResource(R.string.open_minis_copy_token))
                }
            }
            OutlinedButton(onClick = onResetToken, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.open_minis_reset_token))
            }
            Button(
                onClick = onCopyConfig,
                modifier = Modifier.fillMaxWidth(),
                enabled = token.isNotEmpty()
            ) {
                Text(stringResource(R.string.open_minis_copy_config))
            }
            OutlinedButton(onClick = onCopyPrompt, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.open_minis_copy_prompt))
            }
            Text(
                text = stringResource(R.string.open_minis_config_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun LogRow(entry: BridgeLogEntry) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatTime(entry.timestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = entry.toolName,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (entry.isError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.weight(1f)
                )
                entry.updatedCount?.let { count ->
                    Text(
                        text = stringResource(R.string.log_updated_count, count),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = entry.summary,
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.isError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LanguageCard(selected: AppLanguageOption, onSelect: (AppLanguageOption) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.language_title),
                style = MaterialTheme.typography.titleSmall
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selected == AppLanguageOption.SYSTEM,
                    onClick = { onSelect(AppLanguageOption.SYSTEM) },
                    label = { Text(stringResource(R.string.language_system)) }
                )
                FilterChip(
                    selected = selected == AppLanguageOption.ENGLISH,
                    onClick = { onSelect(AppLanguageOption.ENGLISH) },
                    label = { Text(stringResource(R.string.language_english)) }
                )
                FilterChip(
                    selected = selected == AppLanguageOption.CHINESE,
                    onClick = { onSelect(AppLanguageOption.CHINESE) },
                    label = { Text(stringResource(R.string.language_chinese)) }
                )
            }
        }
    }
}

private suspend fun checkHealth(context: Context): BridgeHealth = withContext(Dispatchers.IO) {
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

private fun buildOpenMinisConfig(port: Int, token: String): String = buildJsonObject {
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

private fun buildSortKeyPrompt(): String = listOf(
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

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    val message = ContextCompat.getContextForLanguage(context)
        .getString(R.string.copied_toast, label)
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val powerManager = context.getSystemService(PowerManager::class.java) ?: return false
    return powerManager.isIgnoringBatteryOptimizations(context.packageName)
}

private fun openBatterySettings(context: Context) {
    val detailsIntent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}")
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

private fun formatCountdown(remainingMs: Long): String {
    val totalSeconds = (remainingMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
}

private fun formatTime(timestampMs: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestampMs))

private fun currentLanguageOption(): AppLanguageOption {
    val locales = AppCompatDelegate.getApplicationLocales()
    if (locales.isEmpty) return AppLanguageOption.SYSTEM
    val language = locales[0]?.language.orEmpty()
    return if (language.startsWith("zh")) {
        AppLanguageOption.CHINESE
    } else {
        AppLanguageOption.ENGLISH
    }
}

private fun applyLanguageOption(option: AppLanguageOption) {
    val locales = when (option) {
        AppLanguageOption.SYSTEM -> LocaleListCompat.getEmptyLocaleList()
        AppLanguageOption.ENGLISH -> LocaleListCompat.forLanguageTags("en")
        AppLanguageOption.CHINESE -> LocaleListCompat.forLanguageTags("zh-CN")
    }
    AppCompatDelegate.setApplicationLocales(locales)
}

private enum class AppLanguageOption {
    SYSTEM,
    ENGLISH,
    CHINESE
}

private sealed interface BridgeHealth {
    data object Checking : BridgeHealth

    data class Ok(val version: String, val missingSortKeyCount: Int?) : BridgeHealth

    data class Error(val message: String) : BridgeHealth
}

private const val PORT_MIN = 1024

private const val PORT_MAX = 65535
