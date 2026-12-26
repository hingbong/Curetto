package app.curetto.addons.mcpbridge.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.addons.R
import app.curetto.addons.mcpbridge.data.BridgePreferences
import app.curetto.addons.mcpbridge.data.McpLogBus
import app.curetto.addons.mcpbridge.service.BridgeMcpService
import app.curetto.addons.mcpbridge.service.BridgeRuntime
import kotlinx.coroutines.launch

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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp),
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
                            TextButton(
                                onClick = { McpLogBus.clear() },
                                modifier = Modifier.testTag("bridge_clear_logs_button")
                            ) {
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
}
