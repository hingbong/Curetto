package app.curetto.player.feature.settings

import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterRuleTesterTest {
    @Test
    fun containsIgnoreCaseMatchesCaseInsensitively() {
        val rules = listOf(
            rule(RuleMatchType.CONTAINS_IGNORE_CASE, "vocal"),
            rule(RuleMatchType.CONTAINS_IGNORE_CASE, "missing"),
            rule(RuleMatchType.CONTAINS_IGNORE_CASE, "")
        )

        val results = evaluateFilterRules(rules, "Off VOCAL")

        assertEquals(3, results.size)
        assertTrue(results[0].matched)
        assertFalse(results[0].invalidPattern)
        assertFalse(results[1].matched)
        assertFalse(results[2].matched)
        assertFalse(results[2].invalidPattern)
        assertFalse(evaluateFilterRules(listOf(rules[0]), "").single().matched)
    }

    @Test
    fun regexMatchingHandlesValidInvalidAndEmptyPatterns() {
        val rules = listOf(
            rule(RuleMatchType.REGEX, "inst(?:\\.|umental)"),
            rule(RuleMatchType.REGEX, "["),
            rule(RuleMatchType.REGEX, "")
        )

        val results = evaluateFilterRules(rules, "Track (INST.)")

        assertTrue(results[0].matched)
        assertFalse(results[0].invalidPattern)
        assertFalse(results[1].matched)
        assertTrue(results[1].invalidPattern)
        assertFalse(results[2].matched)
        assertFalse(results[2].invalidPattern)
    }

    @Test
    fun validatesRulePatternsWithoutThrowing() {
        assertTrue(isValidRulePattern("vocal", RuleMatchType.CONTAINS_IGNORE_CASE))
        assertFalse(isValidRulePattern("", RuleMatchType.CONTAINS_IGNORE_CASE))
        assertTrue(isValidRulePattern("inst|karaoke", RuleMatchType.REGEX))
        assertFalse(isValidRulePattern("[unclosed", RuleMatchType.REGEX))
        assertFalse(isValidRulePattern("", RuleMatchType.REGEX))
    }

    private fun rule(matchType: RuleMatchType, pattern: String): FilterRule = FilterRule(
        name = "Test rule",
        pattern = pattern,
        matchType = matchType,
        targetField = RuleTargetField.TITLE_OR_FILENAME
    )
}
