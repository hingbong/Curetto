package app.curetto.addon.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Declarative UI tree rendered by the host.
 *
 * Clicking an [ActionButton] or [Banner] with `actionId` sends
 * `AddonActionRequest(actionId, input)`; [ChoiceChips] sends the input as
 * `{"value":"<option.id>"}`. When an element has an `effect`, the host executes the effect
 * locally without calling the add-on. Fields with `sensitive = true` must be copied with
 * `ClipDescription.EXTRA_IS_SENSITIVE` on API 33+.
 */
@Serializable
data class AddonUiSchema(
    val sections: List<AddonUiElement> = emptyList()
)

/** Base type for host-rendered UI elements. */
@Serializable
sealed class AddonUiElement

/** A titled card grouping nested [elements]. */
@Serializable
@SerialName("card_section")
data class AddonCardSection(
    val title: String,
    val subtitle: String? = null,
    val elements: List<AddonUiElement> = emptyList(),
    val testTag: String? = null
) : AddonUiElement()

/** Visual tone applied to text, banners, and status rows. */
@Serializable
enum class AddonTone {
    NEUTRAL,
    PRIMARY,
    SUCCESS,
    WARNING,
    ERROR,
    INFO
}

/** A label/value pair displayed as a status row. */
@Serializable
@SerialName("status_row")
data class StatusRow(
    val label: String,
    val value: String,
    val tone: AddonTone = AddonTone.NEUTRAL,
    val testTag: String? = null
) : AddonUiElement()

/** An inline message banner with an optional action and local effect. */
@Serializable
@SerialName("banner")
data class Banner(
    val text: String,
    val tone: AddonTone = AddonTone.NEUTRAL,
    val actionLabel: String? = null,
    val actionId: String? = null,
    val effect: AddonEffect? = null,
    val testTag: String? = null
) : AddonUiElement()

/** A button that triggers an add-on action or executes a local effect. */
@Serializable
@SerialName("action_button")
data class ActionButton(
    val label: String,
    val actionId: String? = null,
    val input: String? = null,
    val effect: AddonEffect? = null,
    val enabled: Boolean = true,
    val primary: Boolean = true,
    val testTag: String? = null
) : AddonUiElement()

/** One selectable option inside [ChoiceChips]. */
@Serializable
data class ChoiceChipOption(
    val id: String,
    val label: String,
    val testTag: String? = null
)

/**
 * A single-select chip group. Choosing an option sends [actionId] with the input encoded as
 * `{"value":"<option.id>"}`.
 */
@Serializable
@SerialName("choice_chips")
data class ChoiceChips(
    val label: String,
    val options: List<ChoiceChipOption> = emptyList(),
    val selectedId: String,
    val actionId: String,
    val enabled: Boolean = true,
    val testTag: String? = null
) : AddonUiElement()

/** A button that opens a host text-input dialog and submits the entered value. */
@Serializable
@SerialName("text_input_dialog")
data class TextInputDialog(
    val triggerLabel: String,
    val actionId: String,
    val title: String,
    val message: String? = null,
    val fieldLabel: String,
    val initialValue: String = "",
    val confirmLabel: String,
    val dismissLabel: String,
    val errorMessage: String? = null,
    val numeric: Boolean = false,
    val minValue: Int? = null,
    val maxValue: Int? = null,
    val enabled: Boolean = true,
    val testTag: String? = null
) : AddonUiElement()

/** A button that opens a confirmation dialog and triggers [actionId] on confirm. */
@Serializable
@SerialName("confirm_dialog")
data class ConfirmDialog(
    val triggerLabel: String,
    val actionId: String,
    val title: String,
    val message: String,
    val confirmLabel: String,
    val dismissLabel: String,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val testTag: String? = null
) : AddonUiElement()

/**
 * A read-only field with a copy button. Values with [sensitive] set must be marked with
 * `ClipDescription.EXTRA_IS_SENSITIVE` on API 33+.
 */
@Serializable
@SerialName("copyable_field")
data class CopyableField(
    val label: String,
    val value: String,
    val copyLabel: String,
    val sensitive: Boolean = false,
    val enabled: Boolean = true,
    val testTag: String? = null
) : AddonUiElement()

/** A list of log entries with an optional clear action. */
@Serializable
@SerialName("log_list")
data class LogList(
    val title: String? = null,
    val entries: List<AddonLogItem> = emptyList(),
    val emptyText: String = "",
    val clearLabel: String? = null,
    val clearActionId: String? = null,
    val enabled: Boolean = true,
    val testTag: String? = null
) : AddonUiElement()

/** Static lines rendered at the bottom of the add-on screen. */
@Serializable
@SerialName("footer_lines")
data class FooterLines(
    val lines: List<String> = emptyList(),
    val testTag: String? = null
) : AddonUiElement()
