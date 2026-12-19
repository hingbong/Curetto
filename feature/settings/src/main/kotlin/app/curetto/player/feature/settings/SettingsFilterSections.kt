package app.curetto.player.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.SectionHeader
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField

@Composable
internal fun FilterRulesSection(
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
                TextButton(
                    onClick = onAddClick,
                    modifier = Modifier.testTag("settings_add_rule_button")
                ) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_add),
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_rule_tester_input"),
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
                    painter = painterResource(DesignR.drawable.ic_delete),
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
internal fun AddRuleDialog(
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
    var matchType by rememberSaveable { mutableStateOf(RuleMatchType.CONTAINS_IGNORE_CASE) }
    var targetField by rememberSaveable { mutableStateOf(RuleTargetField.TITLE_OR_FILENAME) }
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
