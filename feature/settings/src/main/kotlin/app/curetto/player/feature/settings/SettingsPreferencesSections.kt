package app.curetto.player.feature.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.SectionHeader
import app.curetto.player.core.model.AppBuildInfo
import app.curetto.player.core.model.AppLanguage
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.ImportResult
import app.curetto.player.core.model.UserPreferences

@Composable
internal fun WhitelistSection(
    paths: List<String>,
    onAddDirectory: () -> Unit,
    onRemovePath: (String) -> Unit,
    onReset: () -> Unit
) {
    Column {
        SectionHeader(
            title = stringResource(R.string.whitelist_title),
            subtitle = stringResource(R.string.whitelist_subtitle)
        )
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (paths.isEmpty()) {
                    Text(
                        text = stringResource(R.string.whitelist_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    paths.forEach { path ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(DesignR.drawable.ic_folder),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = path,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(onClick = { onRemovePath(path) }) {
                                Icon(
                                    painter = painterResource(DesignR.drawable.ic_delete),
                                    contentDescription = stringResource(
                                        R.string.whitelist_remove_description,
                                        path
                                    )
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onAddDirectory,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_add_whitelist_button")
                    ) {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_add),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.whitelist_add_button))
                    }
                    OutlinedButton(
                        onClick = onReset,
                        enabled = paths != listOf(DEFAULT_WHITELIST_PATH),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_reset_whitelist_button")
                    ) {
                        Text(text = stringResource(R.string.whitelist_reset_button))
                    }
                }
                Text(
                    text = stringResource(
                        R.string.whitelist_default_path,
                        DEFAULT_WHITELIST_PATH
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun LibraryToolsSection(
    pinyinFallbackForHan: Boolean,
    onPinyinFallbackForHanChange: (Boolean) -> Unit,
    onOpenFilterAudit: () -> Unit,
    onOpenBridge: () -> Unit
) {
    Column {
        SectionHeader(
            title = stringResource(R.string.library_tools_title),
            subtitle = stringResource(R.string.library_tools_subtitle)
        )
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column {
                SettingsNavigationRow(
                    title = stringResource(R.string.audit_title),
                    subtitle = stringResource(R.string.audit_entry_subtitle),
                    onClick = onOpenFilterAudit,
                    modifier = Modifier.testTag("settings_filter_audit_row")
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsNavigationRow(
                    title = stringResource(R.string.bridge_entry_title),
                    subtitle = stringResource(R.string.bridge_entry_subtitle),
                    onClick = onOpenBridge,
                    modifier = Modifier.testTag("settings_bridge_row")
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.pinyin_fallback_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.pinyin_fallback_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = pinyinFallbackForHan,
                        onCheckedChange = onPinyinFallbackForHanChange,
                        modifier = Modifier.testTag("settings_pinyin_fallback_switch")
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsNavigationRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            painter = painterResource(DesignR.drawable.ic_keyboard_arrow_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

internal fun openBridge(context: Context) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(BRIDGE_PACKAGE)
    if (launchIntent == null) {
        Toast.makeText(
            context,
            context.getString(R.string.bridge_not_installed),
            Toast.LENGTH_SHORT
        ).show()
        return
    }
    runCatching { context.startActivity(launchIntent) }
        .onFailure {
            Toast.makeText(
                context,
                context.getString(R.string.bridge_open_failed),
                Toast.LENGTH_SHORT
            ).show()
        }
}

private const val BRIDGE_PACKAGE = "app.curetto.mcpbridge"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackPreferencesSection(
    preferences: UserPreferences,
    currentLanguage: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    onAudioOffloadingChange: (Boolean) -> Unit,
    onArtworkColorModeChange: (ArtworkColorMode) -> Unit,
    onGridDensityChange: (GridDensity) -> Unit
) {
    Column {
        SectionHeader(
            title = stringResource(R.string.playback_title),
            subtitle = stringResource(R.string.playback_subtitle)
        )
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.language_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = stringResource(R.string.language_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppLanguage.entries.forEach { language ->
                            FilterChip(
                                selected = currentLanguage == language,
                                onClick = { onLanguageChange(language) },
                                label = { Text(text = languageLabel(language)) }
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.audio_offload_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = if (preferences.audioOffloading) {
                                stringResource(R.string.audio_offload_on)
                            } else {
                                stringResource(R.string.audio_offload_off)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = preferences.audioOffloading,
                        onCheckedChange = onAudioOffloadingChange,
                        modifier = Modifier.testTag("settings_audio_offload_switch")
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.artwork_color_mode_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = artworkColorModeDescription(preferences.artworkColorMode),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = preferences.artworkColorMode ==
                                ArtworkColorMode.VIBRANT_FIRST,
                            onClick = {
                                onArtworkColorModeChange(ArtworkColorMode.VIBRANT_FIRST)
                            },
                            label = {
                                Text(text = stringResource(R.string.artwork_color_mode_vibrant))
                            }
                        )
                        FilterChip(
                            selected = preferences.artworkColorMode ==
                                ArtworkColorMode.SYSTEM_DYNAMIC,
                            onClick = {
                                onArtworkColorModeChange(ArtworkColorMode.SYSTEM_DYNAMIC)
                            },
                            label = {
                                Text(text = stringResource(R.string.artwork_color_mode_system))
                            }
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.grid_density_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = gridDensityDescription(preferences.gridDensity),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GridDensity.entries.forEach { density ->
                            FilterChip(
                                selected = preferences.gridDensity == density,
                                onClick = { onGridDensityChange(density) },
                                label = { Text(text = gridDensityLabel(density)) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun languageLabel(language: AppLanguage): String = when (language) {
    AppLanguage.SYSTEM -> stringResource(R.string.language_follow_system)
    AppLanguage.ENGLISH -> stringResource(R.string.language_english)
    AppLanguage.SIMPLIFIED_CHINESE -> stringResource(R.string.language_chinese)
}

@Composable
private fun artworkColorModeDescription(mode: ArtworkColorMode): String = when (mode) {
    ArtworkColorMode.VIBRANT_FIRST ->
        stringResource(R.string.artwork_color_mode_vibrant_desc)
    ArtworkColorMode.SYSTEM_DYNAMIC ->
        stringResource(R.string.artwork_color_mode_system_desc)
}

@Composable
private fun gridDensityLabel(density: GridDensity): String = when (density) {
    GridDensity.COMPACT -> stringResource(R.string.grid_density_compact)
    GridDensity.STANDARD -> stringResource(R.string.grid_density_standard)
    GridDensity.RELAXED -> stringResource(R.string.grid_density_relaxed)
}

@Composable
private fun gridDensityDescription(density: GridDensity): String = when (density) {
    GridDensity.COMPACT -> stringResource(R.string.grid_density_compact_desc)
    GridDensity.STANDARD -> stringResource(R.string.grid_density_standard_desc)
    GridDensity.RELAXED -> stringResource(R.string.grid_density_relaxed_desc)
}

@Composable
internal fun BackupSection(
    status: BackupOperationStatus,
    onExport: () -> Unit,
    onImport: () -> Unit
) {
    val busy = status != BackupOperationStatus.IDLE
    Column {
        SectionHeader(
            title = stringResource(R.string.backup_title),
            subtitle = stringResource(R.string.backup_subtitle)
        )
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.backup_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onExport,
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_backup_export_button")
                    ) {
                        Text(text = stringResource(R.string.backup_export_button))
                    }
                    OutlinedButton(
                        onClick = onImport,
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_backup_import_button")
                    ) {
                        Text(text = stringResource(R.string.backup_import_button))
                    }
                }
                if (busy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = when (status) {
                                BackupOperationStatus.EXPORTING ->
                                    stringResource(R.string.backup_exporting)
                                BackupOperationStatus.IMPORTING ->
                                    stringResource(R.string.backup_importing)
                                BackupOperationStatus.IDLE -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BuildInfoFooter(buildInfo: AppBuildInfo) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = stringResource(R.string.settings_build_commit, buildInfo.gitShortHash),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = stringResource(R.string.settings_build_commit_time, buildInfo.commitTime),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = stringResource(R.string.settings_build_time, buildInfo.buildTime),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun ImportResultDialog(result: ImportResult, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.import_result_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ImportResultRow(
                    label = stringResource(R.string.import_result_inserted_events),
                    count = result.insertedPlayEvents
                )
                ImportResultRow(
                    label = stringResource(R.string.import_result_skipped_duplicates),
                    count = result.skippedDuplicateEvents
                )
                ImportResultRow(
                    label = stringResource(R.string.import_result_merged_playlists),
                    count = result.mergedPlaylists
                )
                ImportResultRow(
                    label = stringResource(R.string.import_result_imported_rules),
                    count = result.importedRules
                )
                ImportResultRow(
                    label = stringResource(R.string.import_result_relinked_tracks),
                    count = result.relinkedTracksCount
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_done))
            }
        }
    )
}

@Composable
private fun ImportResultRow(label: String, count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
