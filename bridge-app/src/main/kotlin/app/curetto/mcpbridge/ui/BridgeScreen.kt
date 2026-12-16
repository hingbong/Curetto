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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
                "Token 已重置，请重新启动服务",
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
                        text = "Curetto Bridge",
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = "本机 Open Minis MCP 排序键桥接控制台",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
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
                        copyToClipboard(context, "MCP 地址", "http://127.0.0.1:$port/mcp")
                    },
                    onCopyToken = {
                        copyToClipboard(context, "Bearer Token", token)
                    },
                    onResetToken = resetToken,
                    onCopyConfig = {
                        copyToClipboard(
                            context,
                            "Open Minis 配置",
                            buildOpenMinisConfig(port, token)
                        )
                    },
                    onCopyPrompt = {
                        copyToClipboard(
                            context,
                            "AI 排序任务 Prompt",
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
                        text = "实时日志",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    if (logs.isNotEmpty()) {
                        TextButton(onClick = { McpLogBus.clear() }) {
                            Text("清空日志")
                        }
                    }
                }
            }
            if (logs.isEmpty()) {
                item {
                    Text(
                        text = "暂无调用记录",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(items = logs, key = { entry -> entry.id }) { entry ->
                    LogRow(entry)
                }
            }
        }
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
                    text = "连接体检",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onRefresh) {
                    Text("重新检测")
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
                            text = "正在检测主应用与签名权限…",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                is BridgeHealth.Ok -> {
                    Text(
                        text = "主应用已就绪 · Curetto ${health.version}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    health.missingSortKeyCount?.let { count ->
                        val ready = count == 0
                        Text(
                            text = if (ready) {
                                "曲库排序键已全部就绪"
                            } else {
                                "待补全排序键：$count 首"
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
                    text = "后台电池策略：无限制",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Text(
                    text = "电池优化已开启：切至后台后系统可能冻结 MCP 连接或断开服务",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                OutlinedButton(onClick = onOpenBatterySettings) {
                    Text("关闭电池限制")
                }
                Text(
                    text = "若主应用被强杀后无法唤起，请同时允许 Curetto 主应用关联启动/不受电池限制。",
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
                text = "MCP 服务",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = if (state.isRunning) {
                    "运行中 http://127.0.0.1:${state.port}/mcp"
                } else {
                    "已停止"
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
                    text = "空闲自动休眠倒计时：${formatCountdown(state.remainingMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            state.error?.let { message ->
                Text(
                    text = "启动失败：$message",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Button(
                onClick = if (state.isRunning) onStop else onStart,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (state.isRunning) "停止" else "启动 MCP 服务")
            }
            OutlinedButton(
                onClick = {
                    portInput = port.toString()
                    showPortDialog = true
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isRunning
            ) {
                Text("修改端口")
            }
            Text(
                text = "空闲自动停止（下次启动生效）",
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
                        label = { Text("$minutes 分钟") },
                        enabled = !state.isRunning
                    )
                }
            }
            Text(
                text = "服务仅监听 127.0.0.1:${if (state.isRunning) state.port else port}，" +
                    "空闲 $idleTimeoutMinutes 分钟无请求自动停止。",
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
            title = { Text("修改 MCP 端口") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "端口范围 1024–65535，保存后下次启动服务时生效。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { input ->
                            portInput = input.filter { char -> char.isDigit() }
                        },
                        label = { Text("端口") },
                        singleLine = true,
                        isError = showPortError
                    )
                    if (showPortError) {
                        Text(
                            text = "端口需在 1024–65535 之间",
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
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPortDialog = false }) {
                    Text("取消")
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
    val tokenLabel = token.ifEmpty { "生成中…" }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Open Minis 极速配置",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "MCP 地址：http://127.0.0.1:$port/mcp\n" +
                    "Bearer Token：$tokenLabel",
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
                    Text("复制 MCP 地址")
                }
                OutlinedButton(
                    onClick = onCopyToken,
                    modifier = Modifier.weight(1f),
                    enabled = token.isNotEmpty()
                ) {
                    Text("复制 Bearer Token")
                }
            }
            OutlinedButton(onClick = onResetToken, modifier = Modifier.fillMaxWidth()) {
                Text("重置 Token")
            }
            Button(
                onClick = onCopyConfig,
                modifier = Modifier.fillMaxWidth(),
                enabled = token.isNotEmpty()
            ) {
                Text("一键复制 Open Minis JSON 配置")
            }
            OutlinedButton(onClick = onCopyPrompt, modifier = Modifier.fillMaxWidth()) {
                Text("复制 AI 排序任务 Prompt")
            }
            Text(
                text = "配置 JSON 含 mcpServers → curetto → url 与 Authorization Header，" +
                    "粘贴到 Open Minis 即可连接本机 127.0.0.1。",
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
                        text = "更新 $count 首",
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

private suspend fun checkHealth(context: Context): BridgeHealth = withContext(Dispatchers.IO) {
    if (!CurettoIpcClient.isTargetInstalled(context)) {
        return@withContext BridgeHealth.Error(
            "未安装 Curetto 主应用（app.curetto.player）"
        )
    }
    CurettoIpcClient(context).ping().fold(
        onSuccess = { ping: IpcPing ->
            if (ping.ok) {
                BridgeHealth.Ok(ping.appVersion, ping.missingSortKeyCount)
            } else {
                BridgeHealth.Error("主应用未就绪")
            }
        },
        onFailure = { error: Throwable ->
            BridgeHealth.Error(
                "无法通过签名权限访问主应用：${error.message ?: error.javaClass.simpleName}"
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
    "请连接本机 Curetto Bridge MCP 服务（使用配置好的 URL 与 Bearer Token）。",
    "1. 分页调用 get_missing_sort_keys 列出待补全排序键的曲目，逐页处理直到全部完成。",
    "2. 为含汉字的日文标题提供准确、官方的全角片假名读音，包括二次元当て字，" +
        "例如「涙×」→「ナミダジャナイ」。",
    "3. 纯英文标题请跳过，不要强行转片假名；纯假名等无需读音的标题也无需处理。",
    "4. 使用 upsert_sort_keys 分批写入：items 数组每项包含 trackFingerprint 以及 " +
        "titleSortKey 和/或 artistSortKey；不要编造 trackFingerprint。",
    "5. 处理完当前页后继续获取下一页，直到没有更多待补全曲目（参考 totalMissing 与 " +
        "hasMore）。"
).joinToString("\n")

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "已复制$label", Toast.LENGTH_SHORT).show()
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
        Toast.makeText(context, "无法打开系统电池设置", Toast.LENGTH_LONG).show()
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

private sealed interface BridgeHealth {
    data object Checking : BridgeHealth

    data class Ok(val version: String, val missingSortKeyCount: Int?) : BridgeHealth

    data class Error(val message: String) : BridgeHealth
}

private const val PORT_MIN = 1024

private const val PORT_MAX = 65535
