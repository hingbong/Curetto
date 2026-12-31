package app.curetto.player.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import app.curetto.player.core.designsystem.R as DesignR

@Composable
internal fun CustomSleepDialog(onSetMinutes: (Int) -> Unit, onBack: () -> Unit) {
    val input = rememberTextFieldState()
    val minutes = parseSleepMinutes(input.text.toString())
    fun startTimer() {
        parseSleepMinutes(input.text.toString())?.let(onSetMinutes)
    }
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text(stringResource(R.string.sleep_timer_custom)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    state = input,
                    label = { Text(stringResource(R.string.sleep_timer_input)) },
                    supportingText = {
                        Text(stringResource(R.string.sleep_timer_range, MAX_SLEEP_MINUTES))
                    },
                    isError = input.text.isNotEmpty() && minutes == null,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    inputTransformation = InputTransformation {
                        if (length > MAX_SLEEP_INPUT_LENGTH) revertAllChanges()
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    onKeyboardAction = KeyboardActionHandler { startTimer() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sleep_minutes")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = ::startTimer,
                enabled = minutes != null,
                modifier = Modifier.testTag("sleep_start")
            ) {
                Text(stringResource(R.string.sleep_timer_start))
            }
        },
        dismissButton = {
            TextButton(onClick = onBack) {
                Text(stringResource(DesignR.string.action_back))
            }
        }
    )
}
