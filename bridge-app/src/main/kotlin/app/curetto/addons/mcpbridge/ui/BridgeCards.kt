package app.curetto.addons.mcpbridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.addons.BuildConfig
import app.curetto.addons.R
import app.curetto.addons.mcpbridge.data.BridgeLogEntry
import app.curetto.addons.mcpbridge.data.BridgePreferences
import app.curetto.addons.mcpbridge.service.BridgeServiceState

@Composable
internal fun BuildInfoFooter() {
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
internal fun HealthCard(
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
                TextButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("bridge_health_refresh_button")
                ) {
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
                OutlinedButton(
                    onClick = onOpenBatterySettings,
                    modifier = Modifier.testTag("bridge_battery_settings_button")
                ) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ServiceCard(
    state: BridgeServiceState,
    port: Int,
    idleTimeoutMinutes: Int,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onChangePort: (Int) -> Unit,
    onChangeIdleTimeout: (Int) -> Unit
) {
    var showPortDialog by rememberSaveable { mutableStateOf(false) }
    var portInput by rememberSaveable { mutableStateOf("") }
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
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bridge_service_toggle_button")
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
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bridge_edit_port_button"),
                enabled = !state.isRunning
            ) {
                Text(stringResource(R.string.service_edit_port))
            }
            Text(
                text = stringResource(R.string.service_idle_timeout_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BridgePreferences.IDLE_TIMEOUT_OPTIONS.forEach { minutes ->
                    FilterChip(
                        selected = idleTimeoutMinutes == minutes,
                        onClick = { onChangeIdleTimeout(minutes) },
                        label = { Text(stringResource(R.string.service_idle_minutes, minutes)) },
                        enabled = !state.isRunning,
                        modifier = Modifier.testTag("bridge_idle_timeout_${minutes}_chip")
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
                        isError = showPortError,
                        modifier = Modifier.testTag("bridge_port_input")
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
                    enabled = validPort,
                    modifier = Modifier.testTag("bridge_port_save_button")
                ) {
                    Text(stringResource(R.string.port_dialog_save))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showPortDialog = false },
                    modifier = Modifier.testTag("bridge_port_cancel_button")
                ) {
                    Text(stringResource(R.string.port_dialog_cancel))
                }
            }
        )
    }
}

@Composable
internal fun OpenMinisCard(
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
                Button(
                    onClick = onCopyUrl,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("bridge_copy_url_button")
                ) {
                    Text(stringResource(R.string.open_minis_copy_url))
                }
                OutlinedButton(
                    onClick = onCopyToken,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("bridge_copy_token_button"),
                    enabled = token.isNotEmpty()
                ) {
                    Text(stringResource(R.string.open_minis_copy_token))
                }
            }
            OutlinedButton(
                onClick = onResetToken,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bridge_reset_token_button")
            ) {
                Text(stringResource(R.string.open_minis_reset_token))
            }
            Button(
                onClick = onCopyConfig,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bridge_copy_config_button"),
                enabled = token.isNotEmpty()
            ) {
                Text(stringResource(R.string.open_minis_copy_config))
            }
            OutlinedButton(
                onClick = onCopyPrompt,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bridge_copy_prompt_button")
            ) {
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
internal fun LogRow(entry: BridgeLogEntry) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LanguageCard(selected: AppLanguageOption, onSelect: (AppLanguageOption) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.language_title),
                style = MaterialTheme.typography.titleSmall
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selected == AppLanguageOption.SYSTEM,
                    onClick = { onSelect(AppLanguageOption.SYSTEM) },
                    label = { Text(stringResource(R.string.language_system)) },
                    modifier = Modifier.testTag("bridge_lang_system_chip")
                )
                FilterChip(
                    selected = selected == AppLanguageOption.ENGLISH,
                    onClick = { onSelect(AppLanguageOption.ENGLISH) },
                    label = { Text(stringResource(R.string.language_english)) },
                    modifier = Modifier.testTag("bridge_lang_english_chip")
                )
                FilterChip(
                    selected = selected == AppLanguageOption.CHINESE,
                    onClick = { onSelect(AppLanguageOption.CHINESE) },
                    label = { Text(stringResource(R.string.language_chinese)) },
                    modifier = Modifier.testTag("bridge_lang_chinese_chip")
                )
            }
        }
    }
}
