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

    @Test
    fun regexLengthBoundaryIsEnforcedConsistently() {
        val exact200 = "ab".repeat(100)
        val over200 = "${exact200}c"
        assertEquals(200, exact200.length)
        assertEquals(201, over200.length)
        assertTrue(isValidRulePattern(exact200, RuleMatchType.REGEX))
        assertFalse(isValidRulePattern(over200, RuleMatchType.REGEX))

        val results = evaluateFilterRules(
            listOf(
                rule(RuleMatchType.REGEX, exact200),
                rule(RuleMatchType.REGEX, over200)
            ),
            over200
        )

        assertTrue(results[0].matched)
        assertFalse(results[0].invalidPattern)
        assertFalse(results[1].matched)
        assertTrue(results[1].invalidPattern)
    }

    @Test
    fun nestedQuantifierPatternsAreInvalidAndNeverMatch() {
        val nestedPatterns = listOf("(a+)+", "(a*)+", "(ab+){2}")
        val rules = nestedPatterns.map { rule(RuleMatchType.REGEX, it) } +
            rule(RuleMatchType.REGEX, "a+")

        val results = evaluateFilterRules(rules, "aaaaab")

        nestedPatterns.forEach { pattern ->
            assertFalse(isValidRulePattern(pattern, RuleMatchType.REGEX))
        }
        assertEquals(nestedPatterns.size + 1, results.size)
        results.take(nestedPatterns.size).forEach { evaluation ->
            assertFalse(evaluation.matched)
            assertTrue(evaluation.invalidPattern)
        }
        assertTrue(results.last().matched)
        assertFalse(results.last().invalidPattern)
    }

    @Test
    fun matchesAgainstTheFullInput() {
        val rules = listOf(
            rule(RuleMatchType.CONTAINS_IGNORE_CASE, "vocal"),
            rule(RuleMatchType.REGEX, "VOCAL$"),
            rule(RuleMatchType.REGEX, "x$")
        )
        val results = evaluateFilterRules(rules, "x".repeat(512) + " vocal")
        assertEquals(listOf(true, true, false), results.map { it.matched })
    }

    private fun rule(matchType: RuleMatchType, pattern: String): FilterRule = FilterRule(
        name = "Test rule",
        pattern = pattern,
        matchType = matchType,
        targetField = RuleTargetField.TITLE_OR_FILENAME
    )
}
