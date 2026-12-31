package app.curetto.player.core.scanner

import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser

class TtmlParserTest {
    private lateinit var originalParserFactory: () -> XmlPullParser

    @Before
    fun setUp() {
        originalParserFactory = TtmlParser.parserFactory
        TtmlParser.parserFactory = { KXmlParser() }
    }

    @After
    fun tearDown() {
        TtmlParser.parserFactory = originalParserFactory
    }
    private val sampleTtml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tt xmlns="http://www.w3.org/ns/ttml"
            xmlns:ttm="http://www.w3.org/ns/ttml#metadata"
            xmlns:itunes="http://music.apple.com/lyric-ttml-internal"
            itunes:timing="Line"
            xml:lang="ja">
          <head>
            <metadata>
              <itunes:translations>
                <itunes:translation xml:lang="en">
                  <itunes:text for="L1">♪</itunes:text>
                  <itunes:text for="L2">I love you</itunes:text>
                  <itunes:text for="L14">♪</itunes:text>
                  <itunes:text for="L21">♪</itunes:text>
                </itunes:translation>
                <itunes:translation xml:lang="zh-Hans">
                  <itunes:text for="L1">♪</itunes:text>
                  <itunes:text for="L2">我喜欢你</itunes:text>
                  <itunes:text for="L14">♪</itunes:text>
                  <itunes:text for="L21">♪</itunes:text>
                </itunes:translation>
                <itunes:translation xml:lang="fr">
                  <itunes:text for="L2">Je t'aime</itunes:text>
                </itunes:translation>
              </itunes:translations>
              <itunes:transliterations>
                <itunes:transliteration xml:lang="en">
                  <itunes:text for="L2">WRONG</itunes:text>
                </itunes:transliteration>
                <itunes:transliteration xml:lang="ja-Latn">
                  <itunes:text for="L1">♪</itunes:text>
                  <itunes:text for="L2">kimi no <span>koto</span> ga suki da</itunes:text>
                  <itunes:text for="L14">♪</itunes:text>
                  <itunes:text for="L21">♪</itunes:text>
                </itunes:transliteration>
              </itunes:transliterations>
            </metadata>
          </head>
          <body>
            <div>
              <p begin="0.000" end="2.500" itunes:key="L1">♪</p>
              <p begin="2.500" end="7.000" itunes:key="L2">君のことが好きだ</p>
              <p begin="57.690" end="1:03.350" itunes:key="L9" itunes:timing="Word">
                <span>Hello</span><span> &amp; </span><span>world</span><span> &lt;3</span>
              </p>
              <p begin="1:05.000" end="1:08.000" itunes:key="L14">♪</p>
              <p begin="1:10.000" end="1:12.000" itunes:key="L21">♪</p>
            </div>
          </body>
        </tt>
    """.trimIndent()

    @Test
    fun clipsNestedLinesToTheirSection() {
        val lines = TtmlParser.parse(
            """
            <tt><body begin="3s">
              <div begin="7s" dur="8s">
                <p begin="2s" end="4s">First</p>
                <p begin="5s" dur="6s">Clipped</p>
                <p begin="9s">Outside</p>
              </div>
              <div><p begin="1s" dur="1s">Earlier</p></div>
            </body></tt>
            """.trimIndent()
        )
        assertEquals(listOf(4000L, 12000L, 15000L), lines.map { it.startTimeMs })
        assertEquals(listOf(5000L, 14000L, 18000L), lines.map { it.endTimeMs })
    }

    @Test
    fun ignoresReversedLineEndsButSkipsReversedSections() {
        val lines = TtmlParser.parse(
            """
            <tt><body>
              <div begin="3s" end="2s"><p begin="0s">Outside</p></div>
              <div><p begin="5s" end="4s">Reversed</p><p begin="6s">Valid</p></div>
            </body></tt>
            """.trimIndent()
        )

        assertEquals(listOf("Reversed", "Valid"), lines.map { it.primaryText })
        assertEquals(5000L, lines.first().startTimeMs)
        assertNull(lines.first().endTimeMs)
    }

    @Test
    fun ignoresMalformedSectionEndAttribute() {
        val lines = TtmlParser.parse(
            """
            <tt><body>
              <div begin="2s" end="bad"><p begin="1s" dur="2s">Kept</p></div>
            </body></tt>
            """.trimIndent()
        )
        assertEquals(listOf("Kept"), lines.map { it.primaryText })
        assertEquals(listOf(3000L), lines.map { it.startTimeMs })
        assertEquals(listOf(5000L), lines.map { it.endTimeMs })
    }

    @Test
    fun usesDurationAndSectionEndWhenLineEndsAreInvalid() {
        val lines = TtmlParser.parse(
            """
            <tt><body>
              <div begin="bad"><p begin="0s">Invalid section</p></div>
              <div begin="2s" end="7s">
                <p begin="1s" end="bad">Clipped</p>
                <p begin="2s" end="9s" dur="1s">Short</p>
                <p begin="3s" end="1s" dur="1s">Reversed</p>
              </div>
            </body></tt>
            """.trimIndent()
        )
        assertEquals(listOf("Clipped", "Short", "Reversed"), lines.map { it.primaryText })
        assertEquals(listOf(3000L, 4000L, 5000L), lines.map { it.startTimeMs })
        assertEquals(listOf(7000L, 5000L, 6000L), lines.map { it.endTimeMs })
    }

    @Test
    fun parsesSampleWithTimingMetadataAndDeduplication() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMAN)
            val lines = TtmlParser.parse(sampleTtml)
            assertEquals(5, lines.size)
            assertEquals(
                listOf(0L, 2_500L, 57_690L, 65_000L, 70_000L),
                lines.map { it.startTimeMs }
            )
            assertEquals(
                listOf(2_500L, 7_000L, 63_350L, 68_000L, 72_000L),
                lines.map { it.endTimeMs }
            )

            val noteFirst = lines[0]
            assertEquals("♪", noteFirst.primaryText)
            assertNull(noteFirst.secondaryText)
            assertNull(noteFirst.transliterationText)

            val threeLayers = lines[1]
            assertEquals("君のことが好きだ", threeLayers.primaryText)
            assertEquals("I love you", threeLayers.secondaryText)
            assertEquals("kimi no koto ga suki da", threeLayers.transliterationText)

            val wordTimed = lines[2]
            assertEquals("Hello & world <3", wordTimed.primaryText)
            assertNull(wordTimed.secondaryText)
            assertNull(wordTimed.transliterationText)

            val noteFourth = lines[3]
            assertEquals("♪", noteFourth.primaryText)
            assertNull(noteFourth.secondaryText)
            assertNull(noteFourth.transliterationText)
            assertEquals(65_000L, noteFourth.startTimeMs)
            assertEquals(68_000L, noteFourth.endTimeMs)

            val noteLast = lines[4]
            assertEquals("♪", noteLast.primaryText)
            assertNull(noteLast.secondaryText)
            assertNull(noteLast.transliterationText)
            assertEquals(70_000L, noteLast.startTimeMs)
            assertEquals(72_000L, noteLast.endTimeMs)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun concatenatesWordTimedSpansWithoutInsertingSpaces() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:itunes="http://music.apple.com/lyric-ttml-internal"
                itunes:timing="Word">
              <body><div>
                <p begin="7.000" end="10.000" itunes:key="L3">
                  <span>みん</span><span>な</span><span>で</span>
                </p>
                <p begin="10.000" end="12.000">
                  <span>Hello</span><span> world</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val lines = TtmlParser.parse(xml)
        assertEquals(2, lines.size)
        assertEquals("みんなで", lines[0].primaryText)
        assertEquals("Hello world", lines[1].primaryText)
    }

    @Test
    fun prefersZhCnThenZhHansTranslationTags() {
        val preferredCn = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head><metadata>
                <itunes:translations>
                  <itunes:translation xml:lang="zh-Hant">
                    <itunes:text for="L1">繁體</itunes:text>
                  </itunes:translation>
                  <itunes:translation xml:lang="zh-CN">
                    <itunes:text for="L1">简体中国</itunes:text>
                  </itunes:translation>
                  <itunes:translation xml:lang="en">
                    <itunes:text for="L1">English</itunes:text>
                  </itunes:translation>
                </itunes:translations>
              </metadata></head>
              <body><div>
                <p begin="1.000" end="2.000" itunes:key="L1">日本語</p>
              </div></body>
            </tt>
        """.trimIndent()
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMAN)
            val fallbackLines = TtmlParser.parse(preferredCn)
            assertEquals("繁體", fallbackLines.single().secondaryText)

            val cnLines = TtmlParser.parse(preferredCn, preferredLocale = Locale.SIMPLIFIED_CHINESE)
            assertEquals("简体中国", cnLines.single().secondaryText)

            val scriptRegion = preferredCn
                .replace("xml:lang=\"zh-CN\"", "xml:lang=\"zh-Hans-CN\"")
                .replace("简体中国", "简体脚本")
            val scriptRegionLines = TtmlParser.parse(
                scriptRegion,
                preferredLocale = Locale.forLanguageTag("zh-Hans-CN")
            )
            assertEquals("简体脚本", scriptRegionLines.single().secondaryText)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun prefersDeviceLanguageOverChineseTranslation() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head><metadata>
                <itunes:translations>
                  <itunes:translation xml:lang="zh-CN">
                    <itunes:text for="L1">中文译文</itunes:text>
                  </itunes:translation>
                  <itunes:translation xml:lang="en-US">
                    <itunes:text for="L1">English translation</itunes:text>
                  </itunes:translation>
                </itunes:translations>
              </metadata></head>
              <body><div>
                <p begin="1.000" end="2.000" itunes:key="L1">日本語</p>
              </div></body>
            </tt>
        """.trimIndent()
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("English translation", TtmlParser.parse(xml).single().secondaryText)
            Locale.setDefault(Locale.ENGLISH)
            assertEquals("English translation", TtmlParser.parse(xml).single().secondaryText)
            Locale.setDefault(Locale.GERMAN)
            assertEquals("中文译文", TtmlParser.parse(xml).single().secondaryText)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun fallsBackToDeviceLanguageThenFirstTranslation() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head><metadata>
                <itunes:translations>
                  <itunes:translation xml:lang="fr">
                    <itunes:text for="L1">Bonjour</itunes:text>
                  </itunes:translation>
                  <itunes:translation xml:lang="ja">
                    <itunes:text for="L1">こんにちは</itunes:text>
                  </itunes:translation>
                </itunes:translations>
              </metadata></head>
              <body><div>
                <p begin="1.000" end="2.000" itunes:key="L1">Hello</p>
              </div></body>
            </tt>
        """.trimIndent()
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.JAPANESE)
            assertEquals("こんにちは", TtmlParser.parse(xml).single().secondaryText)
            Locale.setDefault(Locale.GERMAN)
            val fallbackLines = TtmlParser.parse(xml)
            assertEquals("Bonjour", fallbackLines.single().secondaryText)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun divertsInlineRoleSpansToFallbackFields() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="1.000" end="3.000" xml:id="L1">
                  <span>君の声</span><span ttm:role="x-roman">kimi no koe</span>
                  <span ttm:role="x-translation">你的声音</span>
                  <span ttm:role="x-translation">你的嗓音</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val line = TtmlParser.parse(xml).single()
        assertEquals("君の声", line.primaryText)
        assertEquals("kimi no koe", line.transliterationText)
        assertEquals("你的声音\n你的嗓音", line.secondaryText)
    }

    @Test
    fun headMetadataTakesPrecedenceOverInlineRoleSpans() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:ttm="http://www.w3.org/ns/ttml#metadata"
                xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head><metadata>
                <itunes:translations>
                  <itunes:translation xml:lang="zh-Hans">
                    <itunes:text for="L1">元数据翻译</itunes:text>
                  </itunes:translation>
                </itunes:translations>
              </metadata></head>
              <body><div>
                <p begin="1.000" end="2.000" itunes:key="L1">
                  日本語<span ttm:role="x-translation">行内翻译</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val line = TtmlParser.parse(xml).single()
        assertEquals("日本語", line.primaryText)
        assertEquals("元数据翻译", line.secondaryText)
    }

    @Test
    fun supportsUnprefixedMetadataAndXmlIdFallback() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <head><metadata>
                <translations>
                  <translation xml:lang="zh-CN">
                    <text for="L1">中文译文</text>
                  </translation>
                </translations>
              </metadata></head>
              <body><div>
                <p begin="1.000" end="2.000" xml:id="L1">日本語の行</p>
              </div></body>
            </tt>
        """.trimIndent()
        val line = TtmlParser.parse(xml).single()
        assertEquals("日本語の行", line.primaryText)
        assertEquals("中文译文", line.secondaryText)
    }

    @Test
    fun acceptsAlternateNamespacePrefixes() {
        val xml = """
            <t:tt xmlns:t="http://www.w3.org/ns/ttml"
                xmlns:meta="http://www.w3.org/ns/ttml#metadata"
                xmlns:m="http://music.apple.com/lyric-ttml-internal">
              <t:head><t:metadata>
                <m:translations>
                  <m:translation xml:lang="zh-Hans">
                    <m:text for="L1">译文</m:text>
                  </m:translation>
                </m:translations>
              </t:metadata></t:head>
              <t:body><t:div>
                <t:p begin="1.000" end="2.000" m:key="L1">
                  原文<span meta:role="x-roman">yuanwen</span>
                </t:p>
              </t:div></t:body>
            </t:tt>
        """.trimIndent()
        val line = TtmlParser.parse(xml).single()
        assertEquals("原文", line.primaryText)
        assertEquals("译文", line.secondaryText)
        assertEquals("yuanwen", line.transliterationText)
    }

    @Test
    fun parsesAllTtmlTimeFormatsAndRejectsInvalidValues() {
        assertEquals(0L, TtmlParser.parseTtmlTimeMs("0.000"))
        assertEquals(13_540L, TtmlParser.parseTtmlTimeMs("13.54"))
        assertEquals(57_690L, TtmlParser.parseTtmlTimeMs("57.690"))
        assertEquals(1_200L, TtmlParser.parseTtmlTimeMs("1.2"))
        assertEquals(1_230L, TtmlParser.parseTtmlTimeMs("1.23"))
        assertEquals(1_234L, TtmlParser.parseTtmlTimeMs("1.2345"))
        assertEquals(13_540L, TtmlParser.parseTtmlTimeMs("13,54"))
        assertEquals(63_350L, TtmlParser.parseTtmlTimeMs("1:03.350"))
        assertEquals(63_350L, TtmlParser.parseTtmlTimeMs("01:03.35"))
        assertEquals(63_350L, TtmlParser.parseTtmlTimeMs("0:01:03.350"))
        assertEquals(3_600_000L, TtmlParser.parseTtmlTimeMs("1:00:00.000"))
        assertEquals(1_234L, TtmlParser.parseTtmlTimeMs("1234ms"))
        assertEquals(12_500L, TtmlParser.parseTtmlTimeMs("12.5s"))
        assertEquals(12_500L, TtmlParser.parseTtmlTimeMs("12.5 S"))
        assertEquals(120_000L, TtmlParser.parseTtmlTimeMs("2m"))
        assertEquals(3_600_000L, TtmlParser.parseTtmlTimeMs("1H"))
        assertEquals(12_500L, TtmlParser.parseTtmlTimeMs(" 12.5 s "))

        assertNull(TtmlParser.parseTtmlTimeMs(""))
        assertNull(TtmlParser.parseTtmlTimeMs("   "))
        assertNull(TtmlParser.parseTtmlTimeMs("-1.0"))
        assertNull(TtmlParser.parseTtmlTimeMs("abc"))
        assertNull(TtmlParser.parseTtmlTimeMs("1:2:3:4"))
        assertNull(TtmlParser.parseTtmlTimeMs("1:60.000"))
        assertNull(TtmlParser.parseTtmlTimeMs("1."))
        assertNull(TtmlParser.parseTtmlTimeMs(".5"))
        assertNull(TtmlParser.parseTtmlTimeMs("12xs"))
        assertNull(TtmlParser.parseTtmlTimeMs("9999999999999999999999"))
        assertNull(TtmlParser.parseTtmlTimeMs("999999999999999999h"))
    }

    @Test
    fun handlesMissingBeginEndAndDuration() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div>
                <p begin="bad">Skipped begin</p>
                <p>Skipped missing begin</p>
                <p begin="1.000" dur="2.500">With duration</p>
                <p begin="4.000" end="bad">Bad end</p>
                <p begin="6.000" end="7.000"></p>
              </div></body>
            </tt>
        """.trimIndent()
        val lines = TtmlParser.parse(xml)
        assertEquals(listOf("With duration", "Bad end"), lines.map { it.primaryText })
        assertEquals(1_000L, lines[0].startTimeMs)
        assertEquals(3_500L, lines[0].endTimeMs)
        assertEquals(4_000L, lines[1].startTimeMs)
        assertNull(lines[1].endTimeMs)
    }

    @Test
    fun sortsLinesByStartTimeStably() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div>
                <p begin="5.000" end="6.000">First five</p>
                <p begin="1.000" end="2.000">One</p>
                <p begin="5.000" end="7.000">Second five</p>
              </div></body>
            </tt>
        """.trimIndent()
        val lines = TtmlParser.parse(xml)
        assertEquals(listOf(1_000L, 5_000L, 5_000L), lines.map { it.startTimeMs })
        assertEquals(listOf("One", "First five", "Second five"), lines.map { it.primaryText })
    }

    @Test
    fun parsesUtf16BomAndUtf8BomBytesAndSniffing() {
        val utf16Xml = "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>" +
            "<p begin=\"1.000\" end=\"2.500\">こんにちは &amp; 世界</p>" +
            "</div></body></tt>"
        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            utf16Xml.toByteArray(Charsets.UTF_16LE)
        assertTrue(TtmlParser.looksLikeTtml(utf16Le))
        val utf16Lines = TtmlParser.parse(utf16Le)
        assertEquals(1, utf16Lines.size)
        assertEquals("こんにちは & 世界", utf16Lines[0].primaryText)
        assertEquals(1_000L, utf16Lines[0].startTimeMs)
        assertEquals(2_500L, utf16Lines[0].endTimeMs)

        val utf8Xml = "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>" +
            "<p begin=\"2.000\" end=\"3.000\">UTF8 行</p>" +
            "</div></body></tt>"
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            utf8Xml.toByteArray(Charsets.UTF_8)
        assertTrue(TtmlParser.looksLikeTtml(utf8Bom))
        val utf8Lines = TtmlParser.parse(utf8Bom)
        assertEquals(listOf("UTF8 行"), utf8Lines.map { it.primaryText })

        val bomText = "\uFEFF" + utf8Xml
        assertTrue(TtmlParser.looksLikeTtml(bomText))
        assertEquals(listOf("UTF8 行"), TtmlParser.parse(bomText).map { it.primaryText })

        val leadingWhitespace = "  \n<?xml version=\"1.0\"?><tt></tt>"
        assertTrue(TtmlParser.looksLikeTtml(leadingWhitespace))
        assertFalse(TtmlParser.looksLikeTtml("not xml"))

        val header = "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>" +
            "<p begin=\"1.0\">"
        val paddedXml = header + "a".repeat(508 - header.length) +
            "あいう</p></div></body></tt>"
        val paddedBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            paddedXml.toByteArray(Charsets.UTF_8)
        assertTrue(TtmlParser.looksLikeTtml(paddedBom))
    }

    @Test
    fun malformedEmptyAndOversizedInputsReturnEmptyList() {
        assertTrue(TtmlParser.parse("").isEmpty())
        assertTrue(TtmlParser.parse("   ").isEmpty())
        assertTrue(TtmlParser.parse("not xml at all").isEmpty())
        assertTrue(TtmlParser.parse("<not-ttml/>").isEmpty())
        assertTrue(TtmlParser.parse("<tt><body><div><p begin=\"1.000\">unclosed").isEmpty())
        assertTrue(TtmlParser.parse("<tt><body></body></tt>").isEmpty())
        assertTrue(TtmlParser.parse(ByteArray(0)).isEmpty())
        assertTrue(TtmlParser.parse(ByteArray(TtmlParser.MAX_TTML_BYTES + 1)).isEmpty())
        assertTrue(TtmlParser.parse("x".repeat(TtmlParser.MAX_TTML_BYTES + 1)).isEmpty())
        assertFalse(TtmlParser.looksLikeTtml(ByteArray(0)))
    }

    @Test
    fun rejectsDoctypeDeclarations() {
        val xxe = """
            <!DOCTYPE tt [
              <!ENTITY xxe SYSTEM "file:///etc/passwd">
            ]>
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div><p begin="1.000" end="2.000">&xxe;</p></div></body>
            </tt>
        """.trimIndent()
        assertTrue(TtmlParser.parse(xxe).isEmpty())
    }

    @Test
    fun prefersMatchingChineseScriptOverDocumentOrder() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head><metadata>
                <itunes:translations>
                  <itunes:translation xml:lang="zh-Hant">
                    <itunes:text for="L1">繁體中文</itunes:text>
                  </itunes:translation>
                  <itunes:translation xml:lang="zh-Hans">
                    <itunes:text for="L1">简体中文</itunes:text>
                  </itunes:translation>
                </itunes:translations>
              </metadata></head>
              <body><div>
                <p begin="1.000" end="2.000" itunes:key="L1">日本語</p>
              </div></body>
            </tt>
        """.trimIndent()
        assertEquals(
            "简体中文",
            TtmlParser.parse(xml, preferredLocale = Locale.forLanguageTag("zh-CN"))
                .single().secondaryText
        )
        assertEquals(
            "繁體中文",
            TtmlParser.parse(xml, preferredLocale = Locale.forLanguageTag("zh-TW"))
                .single().secondaryText
        )
    }

    @Test
    fun handlesBrSpacingInvalidEndTimeInlineLangAndPrefixedSniff() {
        val xml = """
            <t:tt xmlns:t="http://www.w3.org/ns/ttml"
                xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <t:body><t:div>
                <t:p begin="5.000" end="2.000">
                  Hello<t:br/>world
                  <t:span ttm:role="x-translation" xml:lang="zh-Hant">繁體</t:span>
                  <t:span ttm:role="x-translation" xml:lang="zh-Hans">简体</t:span>
                </t:p>
              </t:div></t:body>
            </t:tt>
        """.trimIndent()
        assertTrue(TtmlParser.looksLikeTtml(xml))
        val line = TtmlParser.parse(
            xml,
            preferredLocale = Locale.forLanguageTag("zh-CN")
        ).single()
        assertEquals("Hello world", line.primaryText)
        assertNull(line.endTimeMs)
        assertEquals("简体", line.secondaryText)
    }

    @Test
    fun rejectsExcessivelyNestedXml() {
        val depth = 70
        val open = "<div>".repeat(depth)
        val close = "</div>".repeat(depth)
        val xml = "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body>$open" +
            "<p begin=\"1.000\" end=\"2.000\">Deep</p>$close</body></tt>"
        assertTrue(TtmlParser.parse(xml).isEmpty())
    }
}
