package app.curetto.player.core.database

import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetFilterRulesTest {
    @Test
    fun catalogMatchesDocumentedRules() {
        assertEquals(5, PresetFilterRules.all.size)
        assertEquals(
            listOf(
                "Off Vocal",
                "Instrumental",
                "Karaoke",
                "TV MIX / TV Size",
                "Voice Track / 广播剧"
            ),
            PresetFilterRules.all.map { it.name }
        )
        assertTrue(PresetFilterRules.all.all { it.matchType == RuleMatchType.REGEX })
        assertTrue(
            PresetFilterRules.all.all { it.targetField == RuleTargetField.TITLE_OR_FILENAME }
        )
        assertTrue(PresetFilterRules.all.dropLast(1).all { it.isEnabled })
        assertFalse(PresetFilterRules.all.last().isEnabled)
    }

    @Test
    fun patternsMatchRepresentativeTitlesCaseInsensitively() {
        val byName = PresetFilterRules.all.associateBy { it.name }
        assertTrue(matches(byName.getValue("Off Vocal"), "Song (Off Vocal)"))
        assertTrue(matches(byName.getValue("Instrumental"), "Track (inst.)"))
        assertTrue(matches(byName.getValue("Karaoke"), "Song (カラオケ)"))
        assertTrue(matches(byName.getValue("TV MIX / TV Size"), "Opening (TV Size)"))
        assertTrue(matches(byName.getValue("Voice Track / 广播剧"), "Voice Track 01"))
    }

    private fun matches(rule: PresetFilterRule, title: String): Boolean =
        Regex(rule.pattern, RegexOption.IGNORE_CASE).containsMatchIn(title)
}
