package app.curetto.player.core.scanner

import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ByteStreamsTest {
    @Test
    fun readsOnlyUpToTheLimit() {
        val input = byteArrayOf(1, 2, 3, 4).inputStream()
        assertArrayEquals(byteArrayOf(1, 2), ByteStreams.readUpTo(input, 2))
        assertEquals(3, input.read())
        assertArrayEquals(byteArrayOf(4), ByteStreams.readUpTo(input, 8))
    }

    private fun stalled() = object : InputStream() {
        private var called = false

        override fun read(): Int = error("Unexpected single byte read")

        override fun skip(n: Long): Long = 0L

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            check(!called) { "Retried a stalled read" }
            called = true
            return 0
        }
    }

    @Test(expected = IOException::class)
    fun boundedReadsRejectStalledProviders() {
        ByteStreams.readUpTo(stalled(), 4)
    }

    @Test(expected = IOException::class)
    fun skippingRejectsStalledProviders() {
        ByteStreams.skipFully(stalled(), 4L)
    }
}
