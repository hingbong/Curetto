package app.curetto.player.core.scanner

import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import app.curetto.player.core.model.TrackSummary

/** Minimal projection of a track required by the filter rules. */
data class FilterTrack(
    val title: String,
    val fileName: String,
    val relativePath: String,
    val artists: List<String>,
    val durationMs: Long
) {
    companion object {
        fun from(summary: TrackSummary): FilterTrack = FilterTrack(
            title = summary.title,
            fileName = summary.fileName,
            relativePath = summary.relativePath,
            artists = summary.artists,
            durationMs = summary.durationMs
        )
    }
}

data class FilterEvaluation(
    val isExcluded: Boolean,
    val matchedRuleId: Long?,
    val matchedRuleName: String?
)

/**
 * Pre-compiled enabled rules in priority order. Invalid regular expressions are compiled to a
 * never-matching rule so a typo in user input cannot crash a scan or exclude the whole library.
 */
class CompiledFilterRules internal constructor(private val entries: List<CompiledRule>) {
    fun firstMatch(track: FilterTrack): FilterRule? =
        entries.firstOrNull { it.matches(track) }?.rule

    internal class CompiledRule(val rule: FilterRule, private val regex: Regex?) {
        fun matches(track: FilterTrack): Boolean {
            val durationOk =
                rule.maxDurationSec?.let { track.durationMs <= it.toLong() * 1000L } ?: true
            if (!durationOk) return false
            if (rule.pattern.isBlank()) return rule.maxDurationSec != null
            val fields: List<String> = when (rule.targetField) {
                RuleTargetField.TITLE_OR_FILENAME -> listOf(track.title, track.fileName)
                RuleTargetField.RELATIVE_PATH -> listOf(track.relativePath)
                RuleTargetField.ARTIST -> listOf(track.artists.joinToString(" / "))
            }
            return when (rule.matchType) {
                RuleMatchType.CONTAINS_IGNORE_CASE ->
                    fields.any { it.contains(rule.pattern, ignoreCase = true) }
                RuleMatchType.REGEX -> {
                    val compiled = regex ?: return false
                    fields.any { compiled.containsMatchIn(it) }
                }
            }
        }
    }
}

/**
 * Evaluates structured filter rules. Rules are checked in list order; the first matching rule's
 * id/name is returned. A `maxDurationSec` on a rule is an additional condition (the track must
 * be at most that long) and combining it with an empty pattern gives a duration-only rule.
 * REGEX rules are matched case-insensitively so the seeded presets (`off vocal|オフボーカル`,
 * `tv mix|tv size`, ...) also catch title-cased tags.
 */
object FilterEngine {
    fun compile(rules: List<FilterRule>): CompiledFilterRules =
        CompiledFilterRules(rules.filter { it.isEnabled }.map { compileRule(it) })

    fun firstMatch(rules: List<FilterRule>, track: FilterTrack): FilterRule? =
        compile(rules).firstMatch(track)

    fun firstMatch(rules: List<FilterRule>, track: TrackSummary): FilterRule? =
        firstMatch(rules, FilterTrack.from(track))

    fun firstMatch(compiled: CompiledFilterRules, track: TrackSummary): FilterRule? =
        compiled.firstMatch(FilterTrack.from(track))

    fun evaluate(
        rules: List<FilterRule>,
        track: FilterTrack,
        forceIncluded: Boolean
    ): FilterEvaluation = evaluate(compile(rules), track, forceIncluded)

    fun evaluate(
        compiled: CompiledFilterRules,
        track: FilterTrack,
        forceIncluded: Boolean
    ): FilterEvaluation {
        if (forceIncluded) {
            return FilterEvaluation(
                isExcluded = false,
                matchedRuleId = null,
                matchedRuleName = null
            )
        }
        val matched = compiled.firstMatch(track)
        return FilterEvaluation(
            isExcluded = matched != null,
            matchedRuleId = matched?.id,
            matchedRuleName = matched?.name
        )
    }

    private fun compileRule(rule: FilterRule): CompiledFilterRules.CompiledRule {
        val regex = if (rule.matchType == RuleMatchType.REGEX && rule.pattern.isNotBlank()) {
            try {
                Regex(rule.pattern, RegexOption.IGNORE_CASE)
            } catch (e: IllegalArgumentException) {
                null
            }
        } else {
            null
        }
        return CompiledFilterRules.CompiledRule(rule, regex)
    }
}
