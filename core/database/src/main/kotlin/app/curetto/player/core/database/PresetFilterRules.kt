package app.curetto.player.core.database

import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField

/** Definition of a preset filter rule seeded into `filter_rules` on first database creation. */
internal data class PresetFilterRule(
    val name: String,
    val pattern: String,
    val matchType: RuleMatchType,
    val targetField: RuleTargetField,
    val isEnabled: Boolean
)

/** Catalog of the five preset rules; every preset has no duration cap and `isPreset = true`. */
internal object PresetFilterRules {
    val all: List<PresetFilterRule> = listOf(
        titleRule("Off Vocal", "off vocal|オフボーカル"),
        titleRule("Instrumental", "instrumental|\\binst\\.|インスト"),
        titleRule("Karaoke", "karaoke|カラオケ"),
        titleRule("TV MIX / TV Size", "tv mix|tv size"),
        titleRule(
            name = "Voice Track / 广播剧",
            pattern = "voice track|ミニドラマ|ドラマ",
            enabled = false
        )
    )

    private fun titleRule(
        name: String,
        pattern: String,
        enabled: Boolean = true
    ): PresetFilterRule = PresetFilterRule(
        name = name,
        pattern = pattern,
        matchType = RuleMatchType.REGEX,
        targetField = RuleTargetField.TITLE_OR_FILENAME,
        isEnabled = enabled
    )
}
