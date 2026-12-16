package app.curetto.mcpbridge.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
    val serviceState by BridgeRuntime.state.collectAsStateWithLifecycle()
    val logs by McpLogBus.entries.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var health by remember { mutableStateOf<BridgeHealth>(BridgeHealth.Checking) }
    var healthRefresh by remember { mutableIntStateOf(0) }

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
                HealthCard(health = health, onRefresh = { healthRefresh++ })
            }
            item {
                ServiceCard(
                    state = serviceState,
                    port = port,
                    onStart = startService,
                    onStop = stopService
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
                    }
                )
            }
            item {
                Text(
                    text = "实时日志",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 4.dp)
                )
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
private fun HealthCard(health: BridgeHealth, onRefresh: () -> Unit) {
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
                }
                is BridgeHealth.Error -> {
                    Text(
                        text = health.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun ServiceCard(
    state: BridgeServiceState,
    port: Int,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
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
            Text(
                text = "服务仅监听 127.0.0.1:${if (state.isRunning) state.port else port}，" +
                    "10 分钟无请求自动停止。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun OpenMinisCard(
    port: Int,
    token: String,
    onCopyUrl: () -> Unit,
    onCopyToken: () -> Unit,
    onResetToken: () -> Unit,
    onCopyConfig: () -> Unit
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
                BridgeHealth.Ok(ping.appVersion)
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

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "已复制$label", Toast.LENGTH_SHORT).show()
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

    data class Ok(val version: String) : BridgeHealth

    data class Error(val message: String) : BridgeHealth
}
