package app.curetto.player.core.scanner

import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeCharsetDecoderTest {
    @Test
    fun decodesUtf8AndBomVariants() {
        val text = "夜に駆ける"
        assertEquals(text, SafeCharsetDecoder.decode(text.toByteArray(Charsets.UTF_8)))
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            text.toByteArray(Charsets.UTF_8)
        assertEquals(text, SafeCharsetDecoder.decode(utf8Bom))
        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            text.toByteArray(Charsets.UTF_16LE)
        assertEquals(text, SafeCharsetDecoder.decode(utf16Le))
        val utf16Be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            text.toByteArray(Charsets.UTF_16BE)
        assertEquals(text, SafeCharsetDecoder.decode(utf16Be))
        assertTrue(SafeCharsetDecoder.hasUtf16Bom(utf16Le))
        assertFalse(SafeCharsetDecoder.hasUtf16Bom(text.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun prefersWindows31JForJapaneseKanaBytes() {
        val text = "日本語のテスト"
        val bytes = text.toByteArray(Charset.forName("Windows-31J"))
        assertEquals(text, SafeCharsetDecoder.decode(bytes))
    }

    @Test
    fun choosesGb18030WhenTrialDecodeHasNoJapaneseKana() {
        val text = "中文测试"
        val bytes = text.toByteArray(Charset.forName("GB18030"))
        assertEquals(text, SafeCharsetDecoder.decode(bytes))
    }

    @Test
    fun fallsBackToIso88591WhenEveryTrialFails() {
        assertEquals("\u00FF", SafeCharsetDecoder.decode(byteArrayOf(0xFF.toByte())))
    }
}
