package app.curetto.player.feature.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.CurettoSnackbarHost
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.designsystem.text.asString
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding

private val IMPORT_MIME_TYPES = arrayOf(
    "application/json",
    "text/json",
    "text/plain",
    "application/octet-stream"
)

/**
 * Settings destination: whitelist directories, filter rules with a live tester, the filtered
 * track audit and add-on entries, playback/theme preferences and backup export/import.
 */
@Composable
fun SettingsScreen(
    onOpenFilterAudit: () -> Unit,
    onOpenAddons: () -> Unit,
    modifier: Modifier = Modifier
) {
    val viewModel: SettingsViewModel = hiltViewModel()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val addons by viewModel.addons.collectAsStateWithLifecycle()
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
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshAddons()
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
        snackbarHost = { CurettoSnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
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
                contentPadding = PaddingValues(bottom = LocalMiniPlayerPadding.current + 16.dp),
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
                        addons = addons,
                        onOpenFilterAudit = onOpenFilterAudit,
                        onOpenAddons = onOpenAddons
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
