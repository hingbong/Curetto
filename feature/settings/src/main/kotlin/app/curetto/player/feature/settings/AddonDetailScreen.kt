package app.curetto.player.feature.settings

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.addon.api.ActionButton
import app.curetto.addon.api.AddonCardSection
import app.curetto.addon.api.AddonCodec
import app.curetto.addon.api.AddonContract
import app.curetto.addon.api.AddonEffect
import app.curetto.addon.api.AddonLogItem
import app.curetto.addon.api.AddonStatus
import app.curetto.addon.api.AddonTone
import app.curetto.addon.api.AddonUiElement
import app.curetto.addon.api.Banner
import app.curetto.addon.api.ChoiceChips
import app.curetto.addon.api.ConfirmDialog
import app.curetto.addon.api.CopyToClipboard
import app.curetto.addon.api.CopyableField
import app.curetto.addon.api.FooterLines
import app.curetto.addon.api.LaunchAddonPermissionActivity
import app.curetto.addon.api.LogList
import app.curetto.addon.api.OpenAppDetails
import app.curetto.addon.api.OpenBatterySettings
import app.curetto.addon.api.OpenNotificationSettings
import app.curetto.addon.api.ShowMessage
import app.curetto.addon.api.StartAddonForegroundService
import app.curetto.addon.api.StatusRow
import app.curetto.addon.api.TextInputDialog
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.CurettoSnackbarHost
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.core.model.InstalledAddon
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

private val LOG_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private const val SENSITIVE_PREVIEW_MAX_LINES = 3

/** Generic host screen that renders one add-on's status and declarative UI schema. */
@Composable
fun AddonDetailScreen(
    packageName: String,
    addonId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val viewModel: AddonDetailViewModel = hiltViewModel()
    val addon by viewModel.addon.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val remainingMs by viewModel.remainingMs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(packageName, addonId) {
        viewModel.bind(packageName, addonId)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onResume()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        viewModel.onPause()
    }
    LaunchedEffect(viewModel, resources) {
        viewModel.events.collect { event ->
            when (event) {
                is AddonDetailEvent.Effect -> executeAddonEffect(
                    effect = event.effect,
                    context = context,
                    resources = resources,
                    packageName = packageName,
                    snackbarHostState = snackbarHostState,
                    viewModel = viewModel
                )
                is AddonDetailEvent.Message -> {
                    val text = if (event.detail == null) {
                        resources.getString(event.messageRes)
                    } else {
                        resources.getString(event.messageRes, event.detail)
                    }
                    snackbarHostState.showSnackbar(text)
                }
            }
        }
    }

    val onEffect: (AddonEffect) -> Unit = { effect ->
        scope.launch {
            executeAddonEffect(
                effect = effect,
                context = context,
                resources = resources,
                packageName = packageName,
                snackbarHostState = snackbarHostState,
                viewModel = viewModel
            )
        }
    }
    val onAction: (String, String?) -> Unit = { actionId, input ->
        viewModel.performAction(actionId, input)
    }
    val onCopy: (CopyableField) -> Unit = { field ->
        copyToClipboard(context, field.label, field.value, field.sensitive)
        scope.launch {
            snackbarHostState.showSnackbar(
                resources.getString(R.string.addon_copied, field.copyLabel)
            )
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = addon?.descriptor?.name?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.addon_detail_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_arrow_back),
                            contentDescription = stringResource(DesignR.string.action_back)
                        )
                    }
                }
            )
        },
        snackbarHost = { CurettoSnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            val currentAddon = addon
            if (currentAddon == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.addon_unavailable),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                val schema = status?.schema ?: currentAddon.status?.schema
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 720.dp),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = LocalMiniPlayerPadding.current + 16.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        AddonHeader(
                            addon = currentAddon,
                            status = status,
                            remainingMs = remainingMs
                        )
                    }
                    if (currentAddon.isForceStopped || !currentAddon.isAvailable) {
                        item {
                            ForceStoppedWarning(
                                permissionActivityClassName = currentAddon.descriptor
                                    .permissionActivityClassName
                                    ?.takeIf { it.isNotBlank() },
                                onActivate = { className ->
                                    onEffect(
                                        LaunchAddonPermissionActivity(
                                            activityClassName = className
                                        )
                                    )
                                },
                                onOpenAppDetails = { onEffect(OpenAppDetails) }
                            )
                        }
                    }
                    if (schema != null) {
                        items(
                            items = keyElements(schema.sections),
                            key = { keyed -> keyed.stableKey }
                        ) { keyed ->
                            RenderAddonElement(
                                element = keyed.element,
                                onAction = onAction,
                                onEffect = onEffect,
                                onCopy = onCopy
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddonHeader(addon: InstalledAddon, status: AddonStatus?, remainingMs: Long?) {
    val descriptor = addon.descriptor
    val statusText = status?.badgeText?.takeIf { it.isNotBlank() }
        ?: status?.statusLabel?.takeIf { it.isNotBlank() }
    val forceStopped = addon.isForceStopped || !addon.isAvailable
    val quotaExhausted = status?.quotaExhausted == true
    val countdownText = if (status?.isRunning == true && remainingMs != null) {
        stringResource(R.string.addon_auto_stop_countdown, formatCountdown(remainingMs))
    } else {
        null
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("addon_header")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = descriptor.name,
                style = MaterialTheme.typography.titleLarge
            )
            if (descriptor.summary.isNotBlank()) {
                Text(
                    text = descriptor.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = packageAndVersion(addon.packageName, descriptor.version),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (statusText != null || countdownText != null || forceStopped || quotaExhausted) {
                HeaderBadges(
                    statusText = statusText,
                    countdownText = countdownText,
                    forceStopped = forceStopped,
                    quotaExhausted = quotaExhausted
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeaderBadges(
    statusText: String?,
    countdownText: String?,
    forceStopped: Boolean,
    quotaExhausted: Boolean
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (statusText != null) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (countdownText != null) {
            Text(
                text = countdownText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (forceStopped) {
            Text(
                text = stringResource(R.string.addon_badge_force_stopped),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (quotaExhausted) {
            Text(
                text = stringResource(R.string.addon_badge_quota_exhausted),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

@Composable
private fun ForceStoppedWarning(
    permissionActivityClassName: String?,
    onActivate: (String) -> Unit,
    onOpenAppDetails: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("addon_force_stopped_warning")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.addon_force_stopped_warning),
                style = MaterialTheme.typography.bodySmall
            )
            if (permissionActivityClassName != null) {
                Button(onClick = { onActivate(permissionActivityClassName) }) {
                    Text(text = stringResource(R.string.addon_activate_addon))
                }
                OutlinedButton(onClick = onOpenAppDetails) {
                    Text(text = stringResource(R.string.addon_open_app_details))
                }
            } else {
                Button(onClick = onOpenAppDetails) {
                    Text(text = stringResource(R.string.addon_open_app_details))
                }
            }
        }
    }
}

@Composable
private fun RenderAddonElement(
    element: AddonUiElement,
    onAction: (String, String?) -> Unit,
    onEffect: (AddonEffect) -> Unit,
    onCopy: (CopyableField) -> Unit
) {
    when (element) {
        is AddonCardSection -> AddonCardSectionView(element, onAction, onEffect, onCopy)
        is StatusRow -> StatusRowView(element)
        is Banner -> BannerView(element, onAction, onEffect)
        is ActionButton -> ActionButtonView(element, onAction, onEffect)
        is ChoiceChips -> ChoiceChipsView(element, onAction)
        is TextInputDialog -> TextInputDialogView(element, onAction)
        is ConfirmDialog -> ConfirmDialogView(element, onAction)
        is CopyableField -> CopyableFieldView(element, onCopy)
        is LogList -> LogListView(element, onAction)
        is FooterLines -> FooterLinesView(element)
    }
}

@Composable
private fun AddonCardSectionView(
    element: AddonCardSection,
    onAction: (String, String?) -> Unit,
    onEffect: (AddonEffect) -> Unit,
    onCopy: (CopyableField) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .optionalTestTag(element.testTag)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = element.title,
                style = MaterialTheme.typography.titleMedium
            )
            element.subtitle?.takeIf { it.isNotBlank() }?.let { subtitle ->
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            keyElements(element.elements).forEach { keyed ->
                key(keyed.stableKey) {
                    RenderAddonElement(
                        element = keyed.element,
                        onAction = onAction,
                        onEffect = onEffect,
                        onCopy = onCopy
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusRowView(element: StatusRow) {
    val valueColor = when (element.tone) {
        AddonTone.ERROR -> MaterialTheme.colorScheme.error
        AddonTone.WARNING -> MaterialTheme.colorScheme.tertiary
        AddonTone.PRIMARY, AddonTone.SUCCESS -> MaterialTheme.colorScheme.primary
        AddonTone.INFO -> MaterialTheme.colorScheme.secondary
        AddonTone.NEUTRAL -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .optionalTestTag(element.testTag),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (element.label.isNotBlank()) {
            Text(
                text = element.label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = element.value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor
        )
    }
}

@Composable
private fun BannerView(
    element: Banner,
    onAction: (String, String?) -> Unit,
    onEffect: (AddonEffect) -> Unit
) {
    val containerColor = when (element.tone) {
        AddonTone.ERROR -> MaterialTheme.colorScheme.errorContainer
        AddonTone.WARNING -> MaterialTheme.colorScheme.tertiaryContainer
        AddonTone.PRIMARY, AddonTone.INFO -> MaterialTheme.colorScheme.primaryContainer
        AddonTone.SUCCESS -> MaterialTheme.colorScheme.secondaryContainer
        AddonTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when (element.tone) {
        AddonTone.ERROR -> MaterialTheme.colorScheme.onErrorContainer
        AddonTone.WARNING -> MaterialTheme.colorScheme.onTertiaryContainer
        AddonTone.PRIMARY, AddonTone.INFO -> MaterialTheme.colorScheme.onPrimaryContainer
        AddonTone.SUCCESS -> MaterialTheme.colorScheme.onSecondaryContainer
        AddonTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .optionalTestTag(element.testTag)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = element.text,
                style = MaterialTheme.typography.bodySmall
            )
            val label = element.actionLabel
            if (label != null) {
                val effect = element.effect
                val actionId = element.actionId
                if (effect != null || actionId != null) {
                    TextButton(
                        onClick = {
                            if (effect != null) {
                                onEffect(effect)
                            } else if (actionId != null) {
                                onAction(actionId, null)
                            }
                        }
                    ) {
                        Text(text = label)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionButtonView(
    element: ActionButton,
    onAction: (String, String?) -> Unit,
    onEffect: (AddonEffect) -> Unit
) {
    val onClick: () -> Unit = {
        val effect = element.effect
        val actionId = element.actionId
        if (effect != null) {
            onEffect(effect)
        } else if (actionId != null) {
            onAction(actionId, element.input)
        }
    }
    val buttonModifier = Modifier
        .fillMaxWidth()
        .optionalTestTag(element.testTag)
    if (element.primary) {
        Button(
            onClick = onClick,
            enabled = element.enabled,
            modifier = buttonModifier
        ) {
            Text(text = element.label)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = element.enabled,
            modifier = buttonModifier
        ) {
            Text(text = element.label)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceChipsView(element: ChoiceChips, onAction: (String, String?) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (element.label.isNotBlank()) {
            Text(
                text = element.label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            element.options.forEach { option ->
                FilterChip(
                    selected = option.id == element.selectedId,
                    onClick = {
                        onAction(
                            element.actionId,
                            AddonCodec.encodeSingleValueInput(option.id)
                        )
                    },
                    label = { Text(text = option.label) },
                    enabled = element.enabled,
                    modifier = Modifier.optionalTestTag(option.testTag ?: element.testTag)
                )
            }
        }
    }
}

@Composable
private fun TextInputDialogView(element: TextInputDialog, onAction: (String, String?) -> Unit) {
    var showDialog by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf(element.initialValue) }
    val minValue = element.minValue ?: Int.MIN_VALUE
    val maxValue = element.maxValue ?: Int.MAX_VALUE
    OutlinedButton(
        onClick = {
            input = element.initialValue
            showDialog = true
        },
        enabled = element.enabled,
        modifier = Modifier
            .fillMaxWidth()
            .optionalTestTag(element.testTag)
    ) {
        Text(text = element.triggerLabel)
    }
    if (showDialog) {
        val valid = if (element.numeric) {
            validateIntInRange(input, minValue, maxValue)
        } else {
            validateNonEmpty(input)
        }
        val showError = input.isNotEmpty() && !valid
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(text = element.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    element.message?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { value ->
                            input = if (element.numeric) {
                                filterNumericInput(value, allowNegative = minValue < 0)
                            } else {
                                value
                            }
                        },
                        label = { Text(text = element.fieldLabel) },
                        singleLine = true,
                        isError = showError,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (element.numeric && minValue >= 0) {
                                KeyboardType.Number
                            } else {
                                KeyboardType.Text
                            }
                        )
                    )
                    val errorMessage = element.errorMessage
                    if (showError && errorMessage != null) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onAction(element.actionId, AddonCodec.encodeSingleValueInput(input))
                        showDialog = false
                    },
                    enabled = valid
                ) {
                    Text(text = element.confirmLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(text = element.dismissLabel)
                }
            }
        )
    }
}

@Composable
private fun ConfirmDialogView(element: ConfirmDialog, onAction: (String, String?) -> Unit) {
    var showDialog by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(
        onClick = { showDialog = true },
        enabled = element.enabled,
        modifier = Modifier
            .fillMaxWidth()
            .optionalTestTag(element.testTag)
    ) {
        Text(text = element.triggerLabel)
    }
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(text = element.title) },
            text = { Text(text = element.message) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onAction(element.actionId, null)
                        showDialog = false
                    },
                    colors = if (element.destructive) {
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    } else {
                        ButtonDefaults.textButtonColors()
                    }
                ) {
                    Text(text = element.confirmLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(text = element.dismissLabel)
                }
            }
        )
    }
}

@Composable
private fun CopyableFieldView(element: CopyableField, onCopy: (CopyableField) -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .optionalTestTag(element.testTag)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = element.label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = element.value,
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (element.sensitive) {
                    SENSITIVE_PREVIEW_MAX_LINES
                } else {
                    Int.MAX_VALUE
                },
                overflow = if (element.sensitive) {
                    TextOverflow.Ellipsis
                } else {
                    TextOverflow.Clip
                }
            )
            OutlinedButton(
                onClick = { onCopy(element) },
                enabled = element.enabled && element.value.isNotEmpty()
            ) {
                Text(text = element.copyLabel)
            }
        }
    }
}

@Composable
private fun LogListView(element: LogList, onAction: (String, String?) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .optionalTestTag(element.testTag),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val title = element.title
        val clearLabel = element.clearLabel
        val clearActionId = element.clearActionId
        if (title != null || (clearLabel != null && clearActionId != null)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (title != null) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (clearLabel != null && clearActionId != null) {
                    TextButton(
                        onClick = { onAction(clearActionId, null) },
                        enabled = element.enabled
                    ) {
                        Text(text = clearLabel)
                    }
                }
            }
        }
        if (element.entries.isEmpty()) {
            Text(
                text = element.emptyText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            element.entries.forEach { entry ->
                LogEntryRow(entry = entry)
            }
        }
    }
}

@Composable
private fun LogEntryRow(entry: AddonLogItem) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = formatLogTime(entry.timestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (entry.isError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                entry.badgeText?.let { badge ->
                    Text(
                        text = badge,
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
private fun FooterLinesView(element: FooterLines) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .optionalTestTag(element.testTag),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        element.lines.forEach { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private suspend fun executeAddonEffect(
    effect: AddonEffect,
    context: Context,
    resources: Resources,
    packageName: String,
    snackbarHostState: SnackbarHostState,
    viewModel: AddonDetailViewModel
) {
    when (effect) {
        is CopyToClipboard -> {
            copyToClipboard(context, effect.label, effect.text, effect.sensitive)
            snackbarHostState.showSnackbar(
                resources.getString(R.string.addon_copied, effect.label)
            )
        }
        is StartAddonForegroundService -> viewModel.startService(effect.serviceClassName)
        is OpenAppDetails -> {
            val started = tryStartActivity(context, appDetailsIntent(packageName))
            if (!started) {
                snackbarHostState.showSnackbar(
                    resources.getString(R.string.addon_open_settings_failed)
                )
            }
        }
        is OpenBatterySettings -> {
            val started = tryStartActivity(context, appDetailsIntent(packageName)) ||
                tryStartActivity(
                    context,
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                )
            if (!started) {
                snackbarHostState.showSnackbar(
                    resources.getString(R.string.addon_open_settings_failed)
                )
            }
        }
        is OpenNotificationSettings -> {
            val notificationIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            val started = tryStartActivity(context, notificationIntent) ||
                tryStartActivity(context, appDetailsIntent(packageName))
            if (!started) {
                snackbarHostState.showSnackbar(
                    resources.getString(R.string.addon_open_settings_failed)
                )
            }
        }
        is LaunchAddonPermissionActivity -> {
            val started = tryStartActivity(
                context,
                permissionActivityIntent(resources, packageName, effect)
            )
            if (!started) {
                snackbarHostState.showSnackbar(
                    resources.getString(R.string.addon_permission_activity_failed)
                )
            }
        }
        is ShowMessage -> snackbarHostState.showSnackbar(effect.message)
    }
}

private fun appDetailsIntent(packageName: String): Intent = Intent(
    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
    Uri.parse("package:$packageName")
)

private fun permissionActivityIntent(
    resources: Resources,
    packageName: String,
    effect: LaunchAddonPermissionActivity
): Intent = Intent().apply {
    component = ComponentName(packageName, effect.activityClassName)
    putExtra(AddonContract.EXTRA_REQUEST_NOTIFICATIONS, effect.requestNotifications)
    putExtra(AddonContract.EXTRA_RESET_QUOTA, effect.resetQuota)
    putExtra(
        AddonContract.EXTRA_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        effect.requestIgnoreBatteryOptimizations
    )
    val locales = resources.configuration.locales
    if (!locales.isEmpty) {
        val localeTag = locales[0].toLanguageTag()
        if (localeTag.isNotBlank()) {
            putExtra(AddonContract.EXTRA_LOCALE_TAG, localeTag)
        }
    }
}

private fun tryStartActivity(context: Context, intent: Intent): Boolean {
    if (context !is Activity) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

internal fun copyToClipboard(context: Context, label: String, text: String, sensitive: Boolean) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(label, text)
    if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    clipboard.setPrimaryClip(clip)
}

private fun Modifier.optionalTestTag(tag: String?): Modifier =
    if (tag == null) this else testTag(tag)

private data class KeyedElement(val stableKey: String, val element: AddonUiElement)

private fun keyElements(elements: List<AddonUiElement>): List<KeyedElement> {
    val occurrences = HashMap<String, Int>()
    return elements.map { element ->
        val base = element.stableKeyBase()
        val occurrence = occurrences.getOrDefault(base, 0)
        occurrences[base] = occurrence + 1
        KeyedElement(stableKey = "$base#$occurrence", element = element)
    }
}

private fun AddonUiElement.stableKeyBase(): String = when (this) {
    is AddonCardSection -> "card:${testTag ?: title}"
    is StatusRow -> "status:${testTag ?: label}"
    is Banner -> "banner:${testTag ?: actionId ?: tone.name}"
    is ActionButton -> "button:${testTag ?: actionId ?: label}"
    is ChoiceChips -> "chips:${testTag ?: actionId}"
    is TextInputDialog -> "input:${testTag ?: actionId}"
    is ConfirmDialog -> "confirm:${testTag ?: actionId}"
    is CopyableField -> "copy:${testTag ?: label}"
    is LogList -> "logs:${testTag ?: title.orEmpty()}"
    is FooterLines -> "footer:${testTag ?: "lines"}"
}

private fun packageAndVersion(packageName: String, version: String): String =
    if (version.isBlank()) packageName else "$packageName · $version"

private fun formatLogTime(timestampMs: Long): String =
    LOG_TIME_FORMATTER.format(Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault()))
