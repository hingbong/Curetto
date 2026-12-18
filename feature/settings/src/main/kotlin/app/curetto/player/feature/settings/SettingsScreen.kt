package app.curetto.player.feature.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowRight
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.SectionHeader
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.designsystem.text.asString
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.model.AppBuildInfo
import app.curetto.player.core.model.AppLanguage
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.ImportResult
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import app.curetto.player.core.model.UserPreferences

private val IMPORT_MIME_TYPES = arrayOf(
    "application/json",
    "text/json",
    "text/plain",
    "application/octet-stream"
)

/**
 * Settings destination: whitelist directories, filter rules with a live tester, the filtered
 * track audit entry, playback/theme preferences and backup export/import.
 */
@Composable
fun SettingsScreen(onOpenFilterAudit: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel: SettingsViewModel = hiltViewModel()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val operationStatus by viewModel.operationStatus.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val importResult by viewModel.importResult.collectAsStateWithLifecycle()
    val currentLanguage by viewModel.currentLanguage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var ruleTestText by rememberSaveable { mutableStateOf("") }
    var showAddRuleDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.statusMessage.collect { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }

    val directoryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            handlePickedDirectory(context, uri, viewModel)
        }
    }
    val exportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackup(uri.toString())
        }
    }
    val importPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importBackup(uri.toString())
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                Column(
                    modifier = Modifier.padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = 12.dp,
                        bottom = 4.dp
                    )
                ) {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.settings_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item {
                WhitelistSection(
                    paths = preferences.whitelistPaths,
                    onAddDirectory = { directoryPicker.launch(null) },
                    onRemovePath = viewModel::removeWhitelistPath,
                    onReset = viewModel::resetWhitelist
                )
            }
            item {
                FilterRulesSection(
                    rules = rules,
                    testText = ruleTestText,
                    onTestTextChange = { ruleTestText = it },
                    onToggle = viewModel::toggleFilterRule,
                    onDelete = viewModel::deleteFilterRule,
                    onAddClick = { showAddRuleDialog = true }
                )
            }
            item {
                LibraryToolsSection(
                    pinyinFallbackForHan = preferences.pinyinFallbackForHan,
                    onPinyinFallbackForHanChange = viewModel::setPinyinFallbackForHan,
                    onOpenFilterAudit = onOpenFilterAudit,
                    onOpenBridge = { openBridge(context) }
                )
            }
            item {
                PlaybackPreferencesSection(
                    preferences = preferences,
                    currentLanguage = currentLanguage,
                    onLanguageChange = viewModel::setAppLanguage,
                    onAudioOffloadingChange = viewModel::setAudioOffloading,
                    onArtworkColorModeChange = viewModel::setArtworkColorMode,
                    onGridDensityChange = viewModel::setGridDensity
                )
            }
            item {
                BackupSection(
                    status = operationStatus,
                    onExport = { exportPicker.launch(backupFileName()) },
                    onImport = { importPicker.launch(IMPORT_MIME_TYPES) }
                )
            }
            item { BuildInfoFooter(buildInfo = viewModel.buildInfo) }
        }
    }

    if (showAddRuleDialog) {
        AddRuleDialog(
            onDismiss = { showAddRuleDialog = false },
            onConfirm = { name, pattern, matchType, targetField, maxDurationSec ->
                viewModel.addFilterRule(name, pattern, matchType, targetField, maxDurationSec)
                showAddRuleDialog = false
            }
        )
    }

    errorMessage?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(text = stringResource(R.string.notice_title)) },
            text = { Text(text = message.asString()) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) {
                    Text(text = stringResource(DesignR.string.action_ok))
                }
            }
        )
    }

    importResult?.let { result ->
        ImportResultDialog(
            result = result,
            onDismiss = viewModel::dismissImportResult
        )
    }
}

private fun handlePickedDirectory(context: Context, uri: Uri, viewModel: SettingsViewModel) {
    val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
    val relativePath = relativePathFromTreeDocumentId(documentId)
    if (relativePath == null) {
        viewModel.reportError(
            UiText.StringResource(R.string.unrecognized_directory)
        )
        return
    }
    val permissionGranted = runCatching {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
    }.isSuccess
    if (!permissionGranted) {
        viewModel.reportError(UiText.StringResource(R.string.whitelist_permission_failed))
        return
    }
    viewModel.addWhitelistPath(relativePath)
}

@Composable
private fun WhitelistSection(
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
                                imageVector = Icons.Filled.Folder,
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
                                    imageVector = Icons.Filled.Delete,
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
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.whitelist_add_button))
                    }
                    OutlinedButton(
                        onClick = onReset,
                        enabled = paths != listOf(DEFAULT_WHITELIST_PATH),
                        modifier = Modifier.weight(1f)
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
private fun FilterRulesSection(
    rules: List<FilterRule>,
    testText: String,
    onTestTextChange: (String) -> Unit,
    onToggle: (FilterRule, Boolean) -> Unit,
    onDelete: (FilterRule) -> Unit,
    onAddClick: () -> Unit
) {
    Column {
        SectionHeader(
            title = stringResource(R.string.filter_rules_title),
            subtitle = stringResource(R.string.filter_rules_subtitle),
            action = {
                TextButton(onClick = onAddClick) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = stringResource(R.string.filter_rules_add))
                }
            }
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
                Text(
                    text = stringResource(R.string.rule_tester_title),
                    style = MaterialTheme.typography.titleSmall
                )
                OutlinedTextField(
                    value = testText,
                    onValueChange = onTestTextChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(text = stringResource(R.string.rule_tester_input_label)) },
                    placeholder = {
                        Text(text = stringResource(R.string.rule_tester_placeholder))
                    }
                )
                if (testText.isNotBlank()) {
                    RuleTesterResults(rules = rules, testText = testText)
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (rules.isEmpty()) {
                    Text(
                        text = stringResource(R.string.filter_rules_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    rules.forEachIndexed { index, rule ->
                        if (index > 0) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                        RuleRow(
                            rule = rule,
                            onToggle = onToggle,
                            onDelete = onDelete
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RuleTesterResults(rules: List<FilterRule>, testText: String) {
    val evaluations = remember(rules, testText) { evaluateFilterRules(rules, testText) }
    if (rules.isEmpty()) {
        Text(
            text = stringResource(R.string.rule_tester_empty),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    val hitCount = evaluations.count { evaluation ->
        evaluation.matched && evaluation.rule.isEnabled
    }
    Text(
        text = if (hitCount > 0) {
            stringResource(R.string.rule_tester_hit, hitCount)
        } else {
            stringResource(R.string.rule_tester_no_hit)
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (hitCount > 0) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    )
    evaluations.forEach { evaluation ->
        RuleTestRow(evaluation = evaluation)
    }
}

@Composable
private fun RuleTestRow(evaluation: RuleTestEvaluation) {
    val rule = evaluation.rule
    val statusLabel = when {
        evaluation.invalidPattern -> stringResource(R.string.rule_status_invalid)
        evaluation.matched && rule.isEnabled -> stringResource(R.string.rule_status_hit)
        evaluation.matched -> stringResource(R.string.rule_status_hit_disabled)
        else -> stringResource(R.string.rule_status_no_hit)
    }
    val statusColor = when {
        evaluation.invalidPattern -> MaterialTheme.colorScheme.error
        evaluation.matched && rule.isEnabled -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = rule.name,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = statusLabel,
            style = MaterialTheme.typography.labelSmall,
            color = statusColor
        )
    }
}

@Composable
private fun RuleRow(
    rule: FilterRule,
    onToggle: (FilterRule, Boolean) -> Unit,
    onDelete: (FilterRule) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = rule.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (rule.isPreset) {
                    Text(
                        text = stringResource(R.string.rule_preset_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = rule.pattern,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = ruleDescription(rule),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = rule.isEnabled,
            onCheckedChange = { checked -> onToggle(rule, checked) }
        )
        if (!rule.isPreset) {
            IconButton(onClick = { onDelete(rule) }) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = stringResource(
                        R.string.rule_delete_description,
                        rule.name
                    )
                )
            }
        }
    }
}

@Composable
private fun ruleDescription(rule: FilterRule): String {
    val matchLabel = when (rule.matchType) {
        RuleMatchType.CONTAINS_IGNORE_CASE -> stringResource(R.string.rule_match_contains)
        RuleMatchType.REGEX -> stringResource(R.string.rule_match_regex)
    }
    val fieldLabel = when (rule.targetField) {
        RuleTargetField.TITLE_OR_FILENAME -> stringResource(R.string.rule_field_title_filename)
        RuleTargetField.RELATIVE_PATH -> stringResource(R.string.rule_field_relative_path)
        RuleTargetField.ARTIST -> stringResource(R.string.rule_field_artist)
    }
    val maxDurationSec = rule.maxDurationSec
    return if (maxDurationSec == null) {
        stringResource(R.string.rule_description, matchLabel, fieldLabel)
    } else {
        stringResource(
            R.string.rule_description_with_duration,
            matchLabel,
            fieldLabel,
            maxDurationSec
        )
    }
}

@Composable
private fun AddRuleDialog(
    onDismiss: () -> Unit,
    onConfirm: (
        name: String,
        pattern: String,
        matchType: RuleMatchType,
        targetField: RuleTargetField,
        maxDurationSec: Int?
    ) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    var pattern by rememberSaveable { mutableStateOf("") }
    var matchType by remember { mutableStateOf(RuleMatchType.CONTAINS_IGNORE_CASE) }
    var targetField by remember { mutableStateOf(RuleTargetField.TITLE_OR_FILENAME) }
    var maxDurationSecText by rememberSaveable { mutableStateOf("") }

    val trimmedPattern = pattern.trim()
    val patternInvalid = matchType == RuleMatchType.REGEX &&
        trimmedPattern.isNotEmpty() &&
        !isValidRulePattern(trimmedPattern, matchType)
    val maxDurationSec = maxDurationSecText.trim().toIntOrNull()
    val maxDurationInvalid = maxDurationSecText.isNotBlank() &&
        (maxDurationSec == null || maxDurationSec <= 0)
    val canSave = name.isNotBlank() &&
        trimmedPattern.isNotEmpty() &&
        !patternInvalid &&
        !maxDurationInvalid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.add_rule_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { value -> name = value },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text = stringResource(R.string.rule_name_label)) },
                    singleLine = true
                )
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { value -> pattern = value },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text = stringResource(R.string.rule_pattern_label)) },
                    placeholder = {
                        Text(
                            text = if (matchType == RuleMatchType.REGEX) {
                                stringResource(R.string.rule_pattern_placeholder_regex)
                            } else {
                                stringResource(R.string.rule_pattern_placeholder_contains)
                            }
                        )
                    },
                    singleLine = true,
                    isError = patternInvalid,
                    supportingText = if (patternInvalid) {
                        { Text(text = stringResource(R.string.rule_invalid_regex)) }
                    } else {
                        null
                    }
                )
                Text(
                    text = stringResource(R.string.rule_match_type_label),
                    style = MaterialTheme.typography.labelLarge
                )
                ChoiceRow(
                    label = stringResource(R.string.rule_match_contains_option),
                    selected = matchType == RuleMatchType.CONTAINS_IGNORE_CASE,
                    onClick = { matchType = RuleMatchType.CONTAINS_IGNORE_CASE }
                )
                ChoiceRow(
                    label = stringResource(R.string.rule_match_regex_option),
                    selected = matchType == RuleMatchType.REGEX,
                    onClick = { matchType = RuleMatchType.REGEX }
                )
                Text(
                    text = stringResource(R.string.rule_field_label),
                    style = MaterialTheme.typography.labelLarge
                )
                ChoiceRow(
                    label = stringResource(R.string.rule_target_title_filename_option),
                    selected = targetField == RuleTargetField.TITLE_OR_FILENAME,
                    onClick = { targetField = RuleTargetField.TITLE_OR_FILENAME }
                )
                ChoiceRow(
                    label = stringResource(R.string.rule_target_relative_path_option),
                    selected = targetField == RuleTargetField.RELATIVE_PATH,
                    onClick = { targetField = RuleTargetField.RELATIVE_PATH }
                )
                ChoiceRow(
                    label = stringResource(R.string.rule_target_artist_option),
                    selected = targetField == RuleTargetField.ARTIST,
                    onClick = { targetField = RuleTargetField.ARTIST }
                )
                OutlinedTextField(
                    value = maxDurationSecText,
                    onValueChange = { value ->
                        if (value.all { it.isDigit() }) {
                            maxDurationSecText = value
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text = stringResource(R.string.rule_max_duration_label)) },
                    singleLine = true,
                    isError = maxDurationInvalid,
                    supportingText = if (maxDurationInvalid) {
                        { Text(text = stringResource(R.string.rule_max_duration_error)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    onConfirm(
                        name,
                        trimmedPattern,
                        matchType,
                        targetField,
                        if (maxDurationSecText.isBlank()) null else maxDurationSec
                    )
                }
            ) {
                Text(text = stringResource(DesignR.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(DesignR.string.action_cancel))
            }
        }
    )
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun LibraryToolsSection(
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
                    onClick = onOpenFilterAudit
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsNavigationRow(
                    title = stringResource(R.string.bridge_entry_title),
                    subtitle = stringResource(R.string.bridge_entry_subtitle),
                    onClick = onOpenBridge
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
                        onCheckedChange = onPinyinFallbackForHanChange
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsNavigationRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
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
            imageVector = Icons.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun openBridge(context: Context) {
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

@Composable
private fun PlaybackPreferencesSection(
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
                        onCheckedChange = onAudioOffloadingChange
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
private fun BackupSection(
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
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(text = stringResource(R.string.backup_export_button))
                    }
                    OutlinedButton(
                        onClick = onImport,
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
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
private fun BuildInfoFooter(buildInfo: AppBuildInfo) {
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
private fun ImportResultDialog(result: ImportResult, onDismiss: () -> Unit) {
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
