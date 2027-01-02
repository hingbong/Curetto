package app.curetto.player.feature.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.CurettoSnackbarHost
import app.curetto.player.core.designsystem.image.AudioArtworkFetcher
import app.curetto.player.core.designsystem.saf.buildInitialDocumentTreeUri
import app.curetto.player.core.designsystem.saf.relativePathFromExternalTreeUri
import app.curetto.player.core.designsystem.saf.releasePersistableReadWriteGrants
import app.curetto.player.core.designsystem.saf.takePersistableReadWriteGrant
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.designsystem.text.asString
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.core.model.WhitelistPathPolicy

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
    onOpenLyricsManagement: () -> Unit,
    onOpenAddons: () -> Unit,
    modifier: Modifier = Modifier
) {
    val viewModel: SettingsViewModel = hiltViewModel()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val preferencesRepaired by viewModel.preferencesRepaired.collectAsStateWithLifecycle()
    val scanProgress by viewModel.scanProgress.collectAsStateWithLifecycle()
    val whitelistWriteAccess by viewModel.whitelistWriteAccess.collectAsStateWithLifecycle()
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val addons by viewModel.addons.collectAsStateWithLifecycle()
    val operationStatus by viewModel.operationStatus.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val importResult by viewModel.importResult.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current
    val snackbarHostState = remember { SnackbarHostState() }

    var ruleTestText by rememberSaveable { mutableStateOf("") }
    var showAddRuleDialog by rememberSaveable { mutableStateOf(false) }
    var pendingGrantTargetPath by rememberSaveable { mutableStateOf<String?>(null) }
    var hasImagesPermission by remember { mutableStateOf(hasReadMediaImagesPermission(context)) }

    val imagesPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val nowGranted = granted || hasReadMediaImagesPermission(context)
        hasImagesPermission = nowGranted
        if (nowGranted) {
            AudioArtworkFetcher.clearNegativeCache()
        }
    }

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.statusMessage.collect { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshAddons()
        viewModel.refreshWhitelistWriteAccess()
        val nowGranted = hasReadMediaImagesPermission(context)
        if (nowGranted && !hasImagesPermission) {
            AudioArtworkFetcher.clearNegativeCache()
        }
        hasImagesPermission = nowGranted
    }

    val directoryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            handlePickedDirectory(context, uri, viewModel)
        }
    }
    val grantWriteAccessPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val targetPath = pendingGrantTargetPath
        pendingGrantTargetPath = null
        if (uri != null && targetPath != null) {
            handleGrantWhitelistWriteAccess(context, targetPath, uri, viewModel)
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
            val appContext = context.applicationContext
            viewModel.importBackup(uri.toString()) { uris ->
                releasePersistableReadWriteGrants(appContext, uris)
            }
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { CurettoSnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
                ),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    top = innerPadding.calculateTopPadding(),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                    bottom = innerPadding.calculateBottomPadding() +
                        LocalMiniPlayerPadding.current + 16.dp
                ),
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
                        preferencesRepaired = preferencesRepaired,
                        scanProgress = scanProgress,
                        onAddDirectory = {
                            launchPickerSafely(viewModel) { directoryPicker.launch(null) }
                        },
                        onRemovePath = { path ->
                            val appContext = context.applicationContext
                            viewModel.removeWhitelistPath(path) { uris ->
                                releasePersistableReadWriteGrants(appContext, uris)
                            }
                        },
                        onReset = {
                            val appContext = context.applicationContext
                            viewModel.resetWhitelist { uris ->
                                releasePersistableReadWriteGrants(appContext, uris)
                            }
                        },
                        onTriggerScan = { viewModel.triggerScan(forceFull = false) },
                        onTriggerFullScan = { viewModel.triggerScan(forceFull = true) },
                        writeAccessMap = whitelistWriteAccess,
                        onGrantDirectoryWriteAccess = { path ->
                            pendingGrantTargetPath = path
                            launchPickerSafely(
                                viewModel = viewModel,
                                onUnavailable = { pendingGrantTargetPath = null }
                            ) {
                                grantWriteAccessPicker.launch(buildInitialDocumentTreeUri(path))
                            }
                        },
                        whitelistMutationsEnabled =
                        operationStatus != BackupOperationStatus.IMPORTING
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
                        hasImagesPermission = hasImagesPermission,
                        onRequestImagesPermission = {
                            imagesPermissionLauncher.launch(Manifest.permission.READ_MEDIA_IMAGES)
                        },
                        addons = addons,
                        onOpenFilterAudit = onOpenFilterAudit,
                        onOpenLyricsManagement = onOpenLyricsManagement,
                        onOpenAddons = onOpenAddons
                    )
                }
                item {
                    PlaybackPreferencesSection(
                        preferences = preferences,
                        themeMode = preferences.themeMode,
                        onThemeModeChange = viewModel::setThemeMode,
                        onAudioOffloadingChange = viewModel::setAudioOffloading,
                        onArtworkColorModeChange = viewModel::setArtworkColorMode,
                        onGridDensityChange = viewModel::setGridDensity
                    )
                }
                item {
                    BackupSection(
                        status = operationStatus,
                        onExport = {
                            launchPickerSafely(viewModel) { exportPicker.launch(backupFileName()) }
                        },
                        onImport = {
                            launchPickerSafely(viewModel) { importPicker.launch(IMPORT_MIME_TYPES) }
                        }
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

private fun hasReadMediaImagesPermission(context: Context): Boolean = context.checkSelfPermission(
    Manifest.permission.READ_MEDIA_IMAGES
) == PackageManager.PERMISSION_GRANTED

private fun launchPickerSafely(
    viewModel: SettingsViewModel,
    onUnavailable: () -> Unit = {},
    launch: () -> Unit
) {
    try {
        launch()
    } catch (_: ActivityNotFoundException) {
        onUnavailable()
        viewModel.reportError(UiText.StringResource(R.string.saf_picker_unavailable))
    }
}

private fun handleGrantWhitelistWriteAccess(
    context: Context,
    targetPath: String,
    uri: Uri,
    viewModel: SettingsViewModel
) {
    val relativePath = relativePathFromExternalTreeUri(uri)
    if (relativePath == null) {
        viewModel.reportError(UiText.StringResource(R.string.unrecognized_directory))
        return
    }
    val picked = WhitelistPathPolicy.normalize(relativePath)
    val expected = WhitelistPathPolicy.normalize(targetPath)
    if (picked == null || expected == null || !picked.equals(expected, ignoreCase = true)) {
        viewModel.reportError(
            UiText.StringResource(R.string.whitelist_grant_folder_mismatch, targetPath)
        )
        return
    }
    val outcome = takePersistableReadWriteGrant(context, uri)
    if (!outcome.readGranted) {
        viewModel.reportError(UiText.StringResource(R.string.whitelist_permission_failed))
        return
    }
    val appContext = context.applicationContext
    viewModel.grantWhitelistDirectoryWriteAccess(
        targetPath = targetPath,
        treeUri = uri.toString(),
        writeGranted = outcome.writeGranted,
        onReleaseUris = { uris -> releasePersistableReadWriteGrants(appContext, uris) }
    )
}

private fun handlePickedDirectory(context: Context, uri: Uri, viewModel: SettingsViewModel) {
    val relativePath = relativePathFromExternalTreeUri(uri)
    if (relativePath == null) {
        viewModel.reportError(UiText.StringResource(R.string.unrecognized_directory))
        return
    }
    val outcome = takePersistableReadWriteGrant(context, uri)
    if (!outcome.readGranted) {
        viewModel.reportError(UiText.StringResource(R.string.whitelist_permission_failed))
        return
    }
    val appContext = context.applicationContext
    viewModel.addWhitelistPath(
        relativePath = relativePath,
        treeUri = uri.toString(),
        writeGranted = outcome.writeGranted,
        onReleaseUris = { uris -> releasePersistableReadWriteGrants(appContext, uris) }
    )
}
