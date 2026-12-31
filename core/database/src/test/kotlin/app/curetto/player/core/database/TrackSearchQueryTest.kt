package app.curetto.player.core.database

import androidx.sqlite.SQLiteStatement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackSearchQueryTest {
    @Test
    fun shortTermsIncludeMixedCaseUnicodePairs() {
        val variants = parseTrackSearchQuery("юя tv").shortTokenGroups
        assertTrue("Юя" in variants.first())
        assertTrue("Ｔｖ" in variants.last())
    }

    @Test
    fun blankAndWhitespaceQueriesReturnEmpty() {
        val empty = ParsedTrackSearchQuery("", emptyList())
        assertEquals(empty, parseTrackSearchQuery(""))
        assertEquals(empty, parseTrackSearchQuery("   \t\n\u3000\u00A0  "))
        assertTrue(empty.isEmpty)
    }

    @Test
    fun shortAsciiAndCjkQueriesUseLikeGroups() {
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "",
                shortTokenGroups = listOf(
                    listOf("夜"),
                    listOf("TV", "ＴＶ", "ｔｖ", "ｔＶ", "Ｔｖ")
                )
            ),
            parseTrackSearchQuery("夜 TV")
        )
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "",
                shortTokenGroups = listOf(listOf("a", "ａ", "Ａ"))
            ),
            parseTrackSearchQuery("  a  ")
        )
    }

    @Test
    fun longTokensBuildQuotedFts5MatchQuery() {
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "(\"starlight\" OR \"ｓｔａｒｌｉｇｈｔ\" OR \"ＳＴＡＲＬＩＧＨＴ\")",
                shortTokenGroups = emptyList()
            ),
            parseTrackSearchQuery("starlight")
        )
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "(\"starlight\" OR \"ｓｔａｒｌｉｇｈｔ\" OR \"ＳＴＡＲＬＩＧＨＴ\") " +
                    "AND (\"collection\" OR \"ｃｏｌｌｅｃｔｉｏｎ\" OR \"ＣＯＬＬＥＣＴＩＯＮ\")",
                shortTokenGroups = emptyList()
            ),
            parseTrackSearchQuery("starlight   collection")
        )
    }

    @Test
    fun kanjiOnlyLongTokenProducesSingleQuotedPhrase() {
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "\"漢字曲\"",
                shortTokenGroups = emptyList()
            ),
            parseTrackSearchQuery("漢字曲")
        )
    }

    @Test
    fun mixedLongAndShortTokensSplitCorrectly() {
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "(\"ぷりきゅあ\" OR \"プリキュア\" OR \"ﾌﾟﾘｷｭｱ\")",
                shortTokenGroups = listOf(listOf("TV", "ＴＶ", "ｔｖ", "ｔＶ", "Ｔｖ"))
            ),
            parseTrackSearchQuery("プリキュア TV")
        )
    }

    @Test
    fun deduplicatesTokensByNormalizedHiraganaLowercase() {
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "(\"abc\" OR \"ａｂｃ\" OR \"ＡＢＣ\") " +
                    "AND (\"かたかな\" OR \"カタカナ\" OR \"ｶﾀｶﾅ\")",
                shortTokenGroups = listOf(listOf("tv", "ｔｖ", "ｔＶ", "Ｔｖ", "ＴＶ"))
            ),
            parseTrackSearchQuery("abc ABC ＡＢＣ tv TV かたかな カタカナ")
        )
    }

    @Test
    fun preservesAllShortTokensWithoutTruncation() {
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "(\"long\" OR \"ｌｏｎｇ\" OR \"ＬＯＮＧ\")",
                shortTokenGroups = listOf(
                    listOf("ab", "ａｂ", "ａＢ", "Ａｂ", "ＡＢ"),
                    listOf("cd", "ｃｄ", "ｃＤ", "Ｃｄ", "ＣＤ"),
                    listOf("ef", "ｅｆ", "ｅＦ", "Ｅｆ", "ＥＦ")
                )
            ),
            parseTrackSearchQuery("ab cd ef long")
        )
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "",
                shortTokenGroups = listOf(listOf("夜"), listOf("曲"), listOf("歌"))
            ),
            parseTrackSearchQuery("夜 曲 歌")
        )
    }

    @Test
    fun expandsHiraganaKatakanaAndHalfWidthBidirectionally() {
        val fromHiragana = parseTrackSearchQuery("かたかな")
        val fromKatakana = parseTrackSearchQuery("カタカナ")
        assertEquals(fromHiragana, fromKatakana)
        assertEquals(
            "(\"かたかな\" OR \"カタカナ\" OR \"ｶﾀｶﾅ\")",
            fromHiragana.ftsMatchQuery
        )

        val namidaHira = parseTrackSearchQuery("なみだ")
        val namidaKata = parseTrackSearchQuery("ナミダ")
        assertEquals(namidaHira, namidaKata)
        assertEquals("(\"なみだ\" OR \"ナミダ\" OR \"ﾅﾐﾀﾞ\")", namidaKata.ftsMatchQuery)

        val kakeruHira = parseTrackSearchQuery("かける")
        val kakeruKata = parseTrackSearchQuery("カケル")
        assertEquals(kakeruHira, kakeruKata)
        assertEquals("(\"かける\" OR \"カケル\" OR \"ｶｹﾙ\")", kakeruHira.ftsMatchQuery)

        val gutsHalf = parseTrackSearchQuery("ｶﾞｯﾂ")
        val gutsKata = parseTrackSearchQuery("ガッツ")
        val gutsHira = parseTrackSearchQuery("がっつ")
        assertEquals(gutsKata, gutsHalf)
        assertEquals(gutsHira, gutsHalf)
        assertEquals("(\"がっつ\" OR \"ガッツ\" OR \"ｶﾞｯﾂ\")", gutsHalf.ftsMatchQuery)
    }

    @Test
    fun expandsFullWidthAndHalfWidthAsciiBidirectionally() {
        val fromFullWidth = parseTrackSearchQuery("ＡＢＣ")
        val fromHalfWidth = parseTrackSearchQuery("ABC")
        assertEquals(fromHalfWidth, fromFullWidth)
        assertEquals(
            "(\"ABC\" OR \"ＡＢＣ\" OR \"ａｂｃ\")",
            fromHalfWidth.ftsMatchQuery
        )
    }

    @Test
    fun splitsOnFullWidthJapaneseSpace() {
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "",
                shortTokenGroups = listOf(listOf("夜"), listOf("曲"))
            ),
            parseTrackSearchQuery("夜　曲")
        )
    }

    @Test
    fun routesNonBmpTwoCodePointTokenToShortLike() {
        val parsed = parseTrackSearchQuery("🎵a")
        assertEquals("", parsed.ftsMatchQuery)
        assertEquals(listOf(listOf("🎵a", "🎵ａ", "🎵Ａ")), parsed.shortTokenGroups)
    }

    @Test
    fun routesTwoCodePointVoicedKatakanaToShortLike() {
        val fromFull = parseTrackSearchQuery("ガツ")
        val fromHalf = parseTrackSearchQuery("ｶﾞﾂ")
        assertEquals(fromFull, fromHalf)
        assertEquals("", fromFull.ftsMatchQuery)
        assertEquals(listOf(listOf("がつ", "ガツ", "ｶﾞﾂ")), fromFull.shortTokenGroups)
    }

    @Test
    fun escapesDoubleQuotesInFts5Tokens() {
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "(\"a\"\"b\" OR \"ａ＂ｂ\" OR \"Ａ＂Ｂ\")",
                shortTokenGroups = emptyList()
            ),
            parseTrackSearchQuery("a\"b")
        )
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "(\"\"\"hi\"\"\" OR \"＂ｈｉ＂\" OR \"＂ＨＩ＂\")",
                shortTokenGroups = emptyList()
            ),
            parseTrackSearchQuery("\"hi\"")
        )
    }

    @Test
    fun escapesLikeWildcardsAndBackslashes() {
        assertEquals("\\%\\_", escapeLikeQuery("%_"))
        assertEquals("a\\\\b\\%c\\_d", escapeLikeQuery("a\\b%c_d"))
        assertEquals(
            ParsedTrackSearchQuery(
                ftsMatchQuery = "",
                shortTokenGroups = listOf(
                    listOf("\\%\\_", "％＿"),
                    listOf("a\\\\", "ａ＼", "Ａ＼")
                )
            ),
            parseTrackSearchQuery("%_ a\\")
        )
    }

    @Test
    fun sqlBuilderHandlesFtsAndUnlimitedShortTokensAndBindings() {
        val cjkShort = parseTrackSearchQuery("夜 曲 歌 long")
        val cjkRawQuery = visibleTracksFilteredQuery(
            cjkShort,
            sortField = "TITLE",
            ascending = true
        )
        val cjkRecorder = RecordingStatement()
        cjkRawQuery.getBindingFunction()(cjkRecorder)

        assertFalse(cjkRawQuery.sql.contains("json_each"))
        assertTrue(cjkRawQuery.sql.contains("tracks_fts MATCH ?1"))
        assertTrue(cjkRawQuery.sql.contains("LIKE ?2 ESCAPE '\\'"))
        assertTrue(cjkRawQuery.sql.contains("LIKE ?3 ESCAPE '\\'"))
        assertTrue(cjkRawQuery.sql.contains("LIKE ?4 ESCAPE '\\'"))
        assertEquals(
            listOf(
                1 to "(\"long\" OR \"ｌｏｎｇ\" OR \"ＬＯＮＧ\")",
                2 to "%夜%",
                3 to "%曲%",
                4 to "%歌%"
            ),
            cjkRecorder.textBindings
        )
        assertTrue(cjkRecorder.longBindings.isEmpty())

        val asciiShort = parseTrackSearchQuery("ab cd ef long")
        val asciiRawQuery = visibleTracksFilteredQuery(
            asciiShort,
            sortField = "TITLE",
            ascending = true
        )
        val asciiRecorder = RecordingStatement()
        asciiRawQuery.getBindingFunction()(asciiRecorder)

        assertFalse(asciiRawQuery.sql.contains("json_each"))
        assertTrue(asciiRawQuery.sql.contains("tracks_fts MATCH ?1"))
        assertTrue(asciiRawQuery.sql.contains("LIKE ?10 ESCAPE '\\'"))
        assertEquals(
            listOf(
                1 to "(\"long\" OR \"ｌｏｎｇ\" OR \"ＬＯＮＧ\")",
                2 to "%ab%",
                3 to "%ａｂ%",
                4 to "%ａＢ%",
                5 to "%Ａｂ%",
                6 to "%ＡＢ%",
                7 to "%cd%",
                8 to "%ｃｄ%",
                9 to "%ｃＤ%",
                10 to "%Ｃｄ%",
                11 to "%ＣＤ%",
                12 to "%ef%",
                13 to "%ｅｆ%",
                14 to "%ｅＦ%",
                15 to "%Ｅｆ%",
                16 to "%ＥＦ%"
            ),
            asciiRecorder.textBindings
        )
        assertTrue(asciiRecorder.longBindings.isEmpty())
    }

    @Test
    fun sqlBuilderHandlesEmptyQueryAndAllSortFields() {
        val empty = ParsedTrackSearchQuery("", emptyList())
        val pagingTitleAsc = buildPagingVisibleTracksSql(empty, "TITLE", true)
        assertTrue(pagingTitleAsc.bindings.isEmpty())
        assertTrue(pagingTitleAsc.sql.startsWith("WITH filtered AS ("))
        assertTrue(pagingTitleAsc.sql.contains("titleSectionKey AS sectionGroup"))
        assertTrue(pagingTitleAsc.sql.contains("ORDER BY titleSortCategory ASC, titleOrderKey ASC"))
        assertFalse(pagingTitleAsc.sql.contains("tracks_fts"))
        assertFalse(pagingTitleAsc.sql.contains("json_each"))

        val artistDesc = buildVisibleTracksFilteredSql(empty, "ARTIST", false)
        assertTrue(
            artistDesc.sql.contains("ORDER BY artistSortCategory DESC, artistOrderKey DESC")
        )
        val albumAsc = buildVisibleTracksFilteredSql(empty, "ALBUM", true)
        assertTrue(albumAsc.sql.contains("ORDER BY lower(trim(albumName)) ASC, albumName ASC"))
        val albumDesc = buildPagingVisibleTracksSql(empty, "ALBUM", false)
        assertTrue(albumDesc.sql.contains("lower(trim(albumName)) AS sectionGroup"))
        assertTrue(albumDesc.sql.contains("trim(albumName) AS sectionLabel"))
        assertTrue(albumDesc.sql.contains("ORDER BY lower(trim(albumName)) DESC, albumName DESC"))
        val dateDesc = buildVisibleTracksFilteredSql(empty, "DATE_ADDED", false)
        assertTrue(dateDesc.sql.contains("ORDER BY dateAddedMs DESC, titleOrderKey ASC"))
        val durationAsc = buildVisibleSectionRowsSql(empty, "DURATION", true)
        assertTrue(durationAsc.sql.contains("ORDER BY durationMs ASC, titleOrderKey ASC"))
        val unknown = buildVisibleSectionRowsSql(empty, "UNKNOWN", false)
        assertTrue(unknown.sql.contains("ORDER BY titleOrderKey ASC, fileId ASC"))
    }

    @Test
    fun sqlBuilderHandlesBridgeSearchVisibilityAndLimit() {
        val empty = ParsedTrackSearchQuery("", emptyList())
        val excludedFalse = bridgeSearchTracksQuery(empty, includeExcluded = false, limit = 25)
        val recorderVisible = RecordingStatement()
        excludedFalse.getBindingFunction()(recorderVisible)
        assertTrue(excludedFalse.sql.contains("(isExcluded = 0 OR isForceIncluded = 1)"))
        assertTrue(excludedFalse.sql.contains("LIMIT ?1"))
        assertFalse(excludedFalse.sql.contains("json_each"))
        assertTrue(recorderVisible.textBindings.isEmpty())
        assertEquals(listOf(1 to 25L), recorderVisible.longBindings)

        val excludedTrue = bridgeSearchTracksQuery(
            parseTrackSearchQuery("夜"),
            includeExcluded = true,
            limit = 10
        )
        val recorderAll = RecordingStatement()
        excludedTrue.getBindingFunction()(recorderAll)
        assertFalse(excludedTrue.sql.contains("(isExcluded = 0 OR isForceIncluded = 1)"))
        assertTrue(excludedTrue.sql.contains("LIMIT ?2"))
        assertEquals(listOf(1 to "%夜%"), recorderAll.textBindings)
        assertEquals(listOf(2 to 10L), recorderAll.longBindings)
    }

    @Test
    fun capsShortAndFtsTokenGroupsOnOversizedQueries() {
        val shortTokens = (0 until 1_200).joinToString(separator = " ") { index ->
            val first = (0x4E00 + (index / 40)).toChar()
            val second = (0x4E00 + (index % 40)).toChar()
            "$first$second"
        }
        val parsedShort = parseTrackSearchQuery(shortTokens)
        assertEquals("", parsedShort.ftsMatchQuery)
        assertEquals(MAX_SHORT_TOKEN_GROUPS, parsedShort.shortTokenGroups.size)

        val longTokens = (0 until 1_200).joinToString(separator = " ") { index ->
            "tok${index.toString().padStart(4, '0')}"
        }
        val parsedLong = parseTrackSearchQuery(longTokens)
        assertTrue(parsedLong.shortTokenGroups.isEmpty())
        assertEquals(MAX_FTS_TOKEN_GROUPS, parsedLong.ftsMatchQuery.split(" AND ").size)
    }

    @Test
    fun buildsBalancedParenthesizedAndTreeForLargePredicateLists() {
        val oversized = ParsedTrackSearchQuery(
            ftsMatchQuery = "",
            shortTokenGroups = List(120) { index -> listOf("t$index") }
        )
        val built = buildVisibleSectionRowsSql(oversized, sortField = "TITLE", ascending = true)
        val maxDepth = maxParenthesisDepth(built.sql)
        assertTrue(built.sql.contains(") AND ("))
        assertTrue("Expected balanced shallow SQL depth, was $maxDepth", maxDepth in 4..20)
        assertEquals(120, built.bindings.size)

        val bridgeBuilt = buildBridgeSearchTracksSql(
            oversized,
            includeExcluded = false,
            limit = 50
        )
        val bridgeMaxDepth = maxParenthesisDepth(bridgeBuilt.sql)
        assertTrue(bridgeBuilt.sql.contains(") AND ("))
        assertTrue(
            "Expected balanced shallow bridge SQL depth, was $bridgeMaxDepth",
            bridgeMaxDepth in 4..20
        )
    }

    private fun maxParenthesisDepth(sql: String): Int {
        var depth = 0
        var maxDepth = 0
        for (ch in sql) {
            when (ch) {
                '(' -> {
                    depth++
                    if (depth > maxDepth) maxDepth = depth
                }
                ')' -> {
                    depth--
                    assertTrue("Unbalanced closing parenthesis in SQL", depth >= 0)
                }
            }
        }
        assertEquals("Unbalanced opening parenthesis in SQL", 0, depth)
        return maxDepth
    }

    private class RecordingStatement : SQLiteStatement {
        val textBindings = ArrayList<Pair<Int, String>>()
        val longBindings = ArrayList<Pair<Int, Long>>()

        override fun bindBlob(index: Int, value: ByteArray) = Unit

        override fun bindDouble(index: Int, value: Double) = Unit

        override fun bindLong(index: Int, value: Long) {
            longBindings.add(index to value)
        }

        override fun bindText(index: Int, value: String) {
            textBindings.add(index to value)
        }

        override fun bindNull(index: Int) = Unit

        override fun getBlob(index: Int): ByteArray = ByteArray(0)

        override fun getDouble(index: Int): Double = 0.0

        override fun getLong(index: Int): Long = 0L

        override fun getText(index: Int): String = ""

        override fun isNull(index: Int): Boolean = true

        override fun getColumnCount(): Int = 0

        override fun getColumnName(index: Int): String = ""

        override fun getColumnType(index: Int): Int = 0

        override fun step(): Boolean = false

        override fun reset() = Unit

        override fun clearBindings() = Unit

        override fun close() = Unit
    }
}
