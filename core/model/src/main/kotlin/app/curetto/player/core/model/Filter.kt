package app.curetto.player.core.model

enum class RuleMatchType {
    CONTAINS_IGNORE_CASE,
    REGEX
}

enum class RuleTargetField {
    TITLE_OR_FILENAME,
    RELATIVE_PATH,
    ARTIST
}

data class FilterRule(
    val id: Long = 0,
    val name: String,
    val pattern: String,
    val matchType: RuleMatchType,
    val targetField: RuleTargetField,
    val maxDurationSec: Int? = null,
    val isEnabled: Boolean = true,
    val isPreset: Boolean = false
)

data class ExclusionAuditItem(val track: TrackSummary, val matchedRuleName: String?)
