package app.curetto.player.feature.settings

import app.curetto.player.core.model.FilterPatternPolicy
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.RuleMatchType

/** Result of testing one [FilterRule] against the text typed in the rule tester. */
data class RuleTestEvaluation(
    val rule: FilterRule,
    val matched: Boolean,
    val invalidPattern: Boolean
)

/**
 * Evaluates every rule against [text] locally, mirroring the scanner's matching semantics:
 * case-insensitive substring matching for [RuleMatchType.CONTAINS_IGNORE_CASE] and a
 * case-insensitive regular expression for [RuleMatchType.REGEX] compiled via
 * [FilterPatternPolicy]. An invalid or policy-rejected regular expression never matches and is
 * reported through [RuleTestEvaluation.invalidPattern].
 */
fun evaluateFilterRules(
    rules: List<FilterRule>,
    text: String,
    onEachRule: () -> Unit = {}
): List<RuleTestEvaluation> = rules.map { rule ->
    onEachRule()
    when (rule.matchType) {
        RuleMatchType.CONTAINS_IGNORE_CASE -> RuleTestEvaluation(
            rule = rule,
            matched = text.isNotEmpty() &&
                rule.pattern.isNotEmpty() &&
                text.contains(rule.pattern, ignoreCase = true),
            invalidPattern = false
        )
        RuleMatchType.REGEX -> {
            val regex = FilterPatternPolicy.compileRegex(rule.pattern)
            RuleTestEvaluation(
                rule = rule,
                matched = regex != null &&
                    FilterPatternPolicy.findWithBudget(regex, text),
                invalidPattern = rule.pattern.isNotEmpty() && regex == null
            )
        }
    }
}

/** Returns whether [pattern] is usable for [matchType]; empty patterns are never valid. */
fun isValidRulePattern(pattern: String, matchType: RuleMatchType): Boolean {
    if (pattern.isEmpty()) return false
    return when (matchType) {
        RuleMatchType.CONTAINS_IGNORE_CASE -> true
        RuleMatchType.REGEX -> FilterPatternPolicy.compileRegex(pattern) != null
    }
}
