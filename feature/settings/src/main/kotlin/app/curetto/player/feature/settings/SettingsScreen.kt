package app.curetto.player.feature.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.component.SectionHeader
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
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var ruleTestText by rememberSaveable { mutableStateOf("") }
    var showAddRuleDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.statusMessage.collect { message ->
            snackbarHostState.showSnackbar(message)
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
                        text = "设置",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "扫描目录、过滤规则、外观与数据备份",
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
            title = { Text(text = "提示") },
            text = { Text(text = message) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) {
                    Text(text = "知道了")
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
            "无法识别所选目录，请选择内部存储或存储卡中的文件夹"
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
        viewModel.reportError("无法获取该目录的长期读取权限，请重试")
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
            title = "白名单目录",
            subtitle = "仅扫描这些目录下的本地音频（相对存储根目录）"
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
                        text = "尚未添加白名单目录，曲库将为空",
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
                                    contentDescription = "移除 $path"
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
                        Text(text = "添加目录")
                    }
                    OutlinedButton(
                        onClick = onReset,
                        enabled = paths != listOf(DEFAULT_WHITELIST_PATH),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(text = "重置默认")
                    }
                }
                Text(
                    text = "默认目录：$DEFAULT_WHITELIST_PATH",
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
            title = "过滤规则",
            subtitle = "命中规则的曲目会被自动屏蔽，可在审计页单曲豁免",
            action = {
                TextButton(onClick = onAddClick) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "新增规则")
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
                    text = "测试规则",
                    style = MaterialTheme.typography.titleSmall
                )
                OutlinedTextField(
                    value = testText,
                    onValueChange = onTestTextChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(text = "输入歌曲标题") },
                    placeholder = { Text(text = "实时查看会命中哪些规则") }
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
                        text = "暂无过滤规则",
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
            text = "暂无规则可测试",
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
            "命中 $hitCount 条已启用规则，该曲目会被过滤"
        } else {
            "未命中任何已启用规则"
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
        evaluation.invalidPattern -> "正则无效"
        evaluation.matched && rule.isEnabled -> "命中"
        evaluation.matched -> "命中（规则已关闭）"
        else -> "未命中"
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
                        text = "预置",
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
                    contentDescription = "删除规则 ${rule.name}"
                )
            }
        }
    }
}

private fun ruleDescription(rule: FilterRule): String {
    val matchLabel = when (rule.matchType) {
        RuleMatchType.CONTAINS_IGNORE_CASE -> "包含（忽略大小写）"
        RuleMatchType.REGEX -> "正则"
    }
    val fieldLabel = when (rule.targetField) {
        RuleTargetField.TITLE_OR_FILENAME -> "标题/文件名"
        RuleTargetField.RELATIVE_PATH -> "相对路径"
        RuleTargetField.ARTIST -> "艺人"
    }
    val duration = rule.maxDurationSec?.let { seconds -> " · ≤ ${seconds}s" }.orEmpty()
    return "$matchLabel · $fieldLabel$duration"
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
        title = { Text(text = "新增过滤规则") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { value -> name = value },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text = "规则名称") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { value -> pattern = value },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text = "匹配内容") },
                    placeholder = {
                        Text(
                            text = if (matchType == RuleMatchType.REGEX) {
                                "例如 off vocal|オフボーカル"
                            } else {
                                "例如 off vocal"
                            }
                        )
                    },
                    singleLine = true,
                    isError = patternInvalid,
                    supportingText = if (patternInvalid) {
                        { Text(text = "正则表达式无效") }
                    } else {
                        null
                    }
                )
                Text(
                    text = "匹配方式",
                    style = MaterialTheme.typography.labelLarge
                )
                ChoiceRow(
                    label = "包含关键词（忽略大小写）",
                    selected = matchType == RuleMatchType.CONTAINS_IGNORE_CASE,
                    onClick = { matchType = RuleMatchType.CONTAINS_IGNORE_CASE }
                )
                ChoiceRow(
                    label = "正则表达式",
                    selected = matchType == RuleMatchType.REGEX,
                    onClick = { matchType = RuleMatchType.REGEX }
                )
                Text(
                    text = "匹配字段",
                    style = MaterialTheme.typography.labelLarge
                )
                ChoiceRow(
                    label = "标题 / 文件名",
                    selected = targetField == RuleTargetField.TITLE_OR_FILENAME,
                    onClick = { targetField = RuleTargetField.TITLE_OR_FILENAME }
                )
                ChoiceRow(
                    label = "相对路径",
                    selected = targetField == RuleTargetField.RELATIVE_PATH,
                    onClick = { targetField = RuleTargetField.RELATIVE_PATH }
                )
                ChoiceRow(
                    label = "艺人",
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
                    label = { Text(text = "最长时长（秒，可选）") },
                    singleLine = true,
                    isError = maxDurationInvalid,
                    supportingText = if (maxDurationInvalid) {
                        { Text(text = "请输入正整数") }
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
                Text(text = "保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "取消")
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
            title = "曲库与排序",
            subtitle = "过滤审计、Curetto Bridge 排序键补全与拼音归类"
        )
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column {
                SettingsNavigationRow(
                    title = "已过滤曲目审计",
                    subtitle = "查看被屏蔽的伴奏/语音，支持单曲豁免",
                    onClick = onOpenFilterAudit
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsNavigationRow(
                    title = "排序键桥接 (Curetto Bridge)",
                    subtitle = "通过 Open Minis MCP 补全汉字/假名排序键",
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
                            text = "未标注汉字按拼音归类",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "适合华语或中英混排曲库；仅影响展示排序，不改写桥接标记",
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
            "未安装 Curetto Bridge (app.curetto.mcpbridge)",
            Toast.LENGTH_SHORT
        ).show()
        return
    }
    runCatching { context.startActivity(launchIntent) }
        .onFailure {
            Toast.makeText(context, "无法打开 Curetto Bridge", Toast.LENGTH_SHORT).show()
        }
}

private const val BRIDGE_PACKAGE = "app.curetto.mcpbridge"

@Composable
private fun PlaybackPreferencesSection(
    preferences: UserPreferences,
    onAudioOffloadingChange: (Boolean) -> Unit,
    onArtworkColorModeChange: (ArtworkColorMode) -> Unit,
    onGridDensityChange: (GridDensity) -> Unit
) {
    Column {
        SectionHeader(
            title = "播放与外观",
            subtitle = "音频直通、封面取色与网格密度"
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "音频 Offload",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = if (preferences.audioOffloading) {
                                "已开启：启用硬件音频直通"
                            } else {
                                "已关闭：使用默认音频输出路径"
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
                        text = "封面取色模式",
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
                            label = { Text(text = "封面取色") }
                        )
                        FilterChip(
                            selected = preferences.artworkColorMode ==
                                ArtworkColorMode.SYSTEM_DYNAMIC,
                            onClick = {
                                onArtworkColorModeChange(ArtworkColorMode.SYSTEM_DYNAMIC)
                            },
                            label = { Text(text = "系统动态取色") }
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "网格密度",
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

private fun artworkColorModeDescription(mode: ArtworkColorMode): String = when (mode) {
    ArtworkColorMode.VIBRANT_FIRST ->
        "当前：从封面提取主色生成主题（Android 12+ 也可切换系统动态取色）"
    ArtworkColorMode.SYSTEM_DYNAMIC ->
        "当前：跟随系统壁纸动态取色（Android 12+，旧版本自动回退）"
}

private fun gridDensityLabel(density: GridDensity): String = when (density) {
    GridDensity.COMPACT -> "紧凑"
    GridDensity.STANDARD -> "标准"
    GridDensity.RELAXED -> "宽松"
}

private fun gridDensityDescription(density: GridDensity): String = when (density) {
    GridDensity.COMPACT -> "当前：紧凑（专辑/艺人网格最小 132dp）"
    GridDensity.STANDARD -> "当前：标准（专辑/艺人网格最小 156dp）"
    GridDensity.RELAXED -> "当前：宽松（专辑/艺人网格最小 184dp）"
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
            title = "备份与恢复",
            subtitle = "导出或导入 curetto-backup-v1.json"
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
                    text = "备份包含播放记录、歌单、过滤规则、单曲豁免与偏好设置。" +
                        "导入会按 eventUuid / playlistUuid 幂等合并，" +
                        "不会删除现有数据。",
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
                        Text(text = "导出备份")
                    }
                    OutlinedButton(
                        onClick = onImport,
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(text = "导入备份")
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
                                BackupOperationStatus.EXPORTING -> "正在导出备份…"
                                BackupOperationStatus.IMPORTING -> "正在导入备份…"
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
private fun ImportResultDialog(result: ImportResult, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "导入完成") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ImportResultRow(label = "新增播放记录", count = result.insertedPlayEvents)
                ImportResultRow(
                    label = "跳过重复播放记录",
                    count = result.skippedDuplicateEvents
                )
                ImportResultRow(label = "合并歌单", count = result.mergedPlaylists)
                ImportResultRow(label = "导入过滤规则", count = result.importedRules)
                ImportResultRow(
                    label = "重新关联本机曲目",
                    count = result.relinkedTracksCount
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "完成")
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
