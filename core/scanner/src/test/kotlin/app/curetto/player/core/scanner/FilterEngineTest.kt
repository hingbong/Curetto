package app.curetto.player.core.scanner

import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterEngineTest {
    private val offVocal = FilterRule(
        id = 1L,
        name = "Off Vocal",
        pattern = "off vocal|オフボーカル",
        matchType = RuleMatchType.REGEX,
        targetField = RuleTargetField.TITLE_OR_FILENAME,
        isEnabled = true,
        isPreset = true
    )

    private fun track(
        title: String = "Song",
        fileName: String = "$title.flac",
        relativePath: String = "Music/sync/Album/",
        artists: List<String> = listOf("Artist"),
        durationMs: Long = 200_000L
    ): FilterTrack = FilterTrack(title, fileName, relativePath, artists, durationMs)

    @Test
    fun regexPresetMatchesTitleCaseInsensitively() {
        assertEquals(offVocal, FilterEngine.firstMatch(listOf(offVocal), track("Song (Off Vocal)")))
        assertEquals(offVocal, FilterEngine.firstMatch(listOf(offVocal), track("Song (オフボーカル)")))
        assertNull(FilterEngine.firstMatch(listOf(offVocal), track("Normal Song")))
    }

    @Test
    fun targetsTitleFileNamePathAndJoinedArtists() {
        val byTitle =
            rule(
                2L,
                "Title",
                "special",
                RuleMatchType.CONTAINS_IGNORE_CASE,
                RuleTargetField.TITLE_OR_FILENAME
            )
        val byFileName =
            rule(
                3L,
                "File",
                "song.flac",
                RuleMatchType.CONTAINS_IGNORE_CASE,
                RuleTargetField.TITLE_OR_FILENAME
            )
        val byPath =
            rule(
                4L,
                "Path",
                "compilation",
                RuleMatchType.CONTAINS_IGNORE_CASE,
                RuleTargetField.RELATIVE_PATH
            )
        val byArtist = rule(5L, "Artist", "a / b", RuleMatchType.REGEX, RuleTargetField.ARTIST)
        assertEquals(
            2L,
            FilterEngine.firstMatch(listOf(byTitle), track(title = "A Special Song"))?.id
        )
        assertEquals(3L, FilterEngine.firstMatch(listOf(byFileName), track())?.id)
        assertEquals(
            4L,
            FilterEngine.firstMatch(
                listOf(byPath),
                track(relativePath = "Music/sync/Compilation/")
            )?.id
        )
        assertEquals(
            5L,
            FilterEngine.firstMatch(
                listOf(byArtist),
                track(artists = listOf("A", "B"))
            )?.id
        )
        assertNull(
            FilterEngine.firstMatch(
                listOf(byArtist),
                track(artists = listOf("A", "C"))
            )
        )
    }

    @Test
    fun returnsFirstMatchingRuleInOrder() {
        val titleRule =
            rule(
                10L,
                "Title",
                "song",
                RuleMatchType.CONTAINS_IGNORE_CASE,
                RuleTargetField.TITLE_OR_FILENAME
            )
        val artistRule =
            rule(
                11L,
                "Artist",
                "artist",
                RuleMatchType.CONTAINS_IGNORE_CASE,
                RuleTargetField.ARTIST
            )
        val matched = FilterEngine.firstMatch(listOf(titleRule, artistRule), track())
        assertEquals(10L, matched?.id)
        assertEquals("Title", matched?.name)
    }

    @Test
    fun ignoresDisabledRules() {
        val disabled = offVocal.copy(isEnabled = false)
        assertNull(FilterEngine.firstMatch(listOf(disabled), track("Song (Off Vocal)")))
    }

    @Test
    fun invalidRegexNeverMatchesAndDoesNotThrow() {
        val broken =
            rule(
                20L,
                "Broken",
                "([unclosed",
                RuleMatchType.REGEX,
                RuleTargetField.TITLE_OR_FILENAME
            )
        assertNull(FilterEngine.firstMatch(listOf(broken), track("Song")))
    }

    @Test
    fun maxDurationSecIsAdditionalCondition() {
        val shortInterlude = FilterRule(
            id = 30L,
            name = "Short Interlude",
            pattern = "interlude",
            matchType = RuleMatchType.CONTAINS_IGNORE_CASE,
            targetField = RuleTargetField.TITLE_OR_FILENAME,
            maxDurationSec = 90,
            isEnabled = true,
            isPreset = false
        )
        assertEquals(
            30L,
            FilterEngine.firstMatch(
                listOf(shortInterlude),
                track("Interlude", durationMs = 60_000L)
            )?.id
        )
        assertNull(
            FilterEngine.firstMatch(
                listOf(shortInterlude),
                track("Interlude", durationMs = 120_000L)
            )
        )
        val durationOnly = shortInterlude.copy(id = 31L, pattern = "", maxDurationSec = 30)
        assertEquals(
            31L,
            FilterEngine.firstMatch(
                listOf(durationOnly),
                track("Anything", durationMs = 20_000L)
            )?.id
        )
        assertNull(
            FilterEngine.firstMatch(listOf(durationOnly), track("Anything", durationMs = 40_000L))
        )
        val blankNoDuration = shortInterlude.copy(id = 32L, pattern = "", maxDurationSec = null)
        assertNull(
            FilterEngine.firstMatch(
                listOf(blankNoDuration),
                track("Anything", durationMs = 20_000L)
            )
        )
    }

    @Test
    fun forceIncludedOverridesMatchingRule() {
        val excluded = FilterEngine.evaluate(
            listOf(offVocal),
            track("Song (Off Vocal)"),
            forceIncluded = false
        )
        assertTrue(excluded.isExcluded)
        assertEquals(1L, excluded.matchedRuleId)
        assertEquals("Off Vocal", excluded.matchedRuleName)
        val overridden = FilterEngine.evaluate(
            listOf(offVocal),
            track("Song (Off Vocal)"),
            forceIncluded = true
        )
        assertFalse(overridden.isExcluded)
        assertNull(overridden.matchedRuleId)
        assertNull(overridden.matchedRuleName)
        val clean = FilterEngine.evaluate(listOf(offVocal), track("Song"), forceIncluded = false)
        assertFalse(clean.isExcluded)
        assertNull(clean.matchedRuleName)
    }

    private fun rule(
        id: Long,
        name: String,
        pattern: String,
        matchType: RuleMatchType,
        targetField: RuleTargetField
    ): FilterRule = FilterRule(
        id = id,
        name = name,
        pattern = pattern,
        matchType = matchType,
        targetField = targetField,
        isEnabled = true,
        isPreset = false
    )
}
