package app.curetto.player.core.scanner

import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * Bounded pure-Kotlin ISO BMFF (MP4/M4A/ALAC) box reader.
 *
 * Records the `mdat` payload range for [FingerprintGenerator], extracts `format`, `sampleRate`,
 * `bitDepth` and `bitRate` from `moov/trak/mdia/minf/stbl/stsd` (`alac` and `mp4a` entries),
 * extracts read-only lyrics from `moov/udta/meta/ilst/©lyr`, and flags [AudioTags.hasArtwork] when
 * `moov/udta/meta/ilst/covr` is non-empty without buffering its payload.
 */
object Mp4TagReader {
    private const val MAX_TOTAL_BOXES = 512
    private const val MAX_DEPTH = 12
    private const val MAX_STSD_BYTES = 64 * 1024
    private const val MAX_STSD_ENTRIES = 64
    private const val MAX_LYRICS_BYTES = 2 * 1024 * 1024
    private const val ILST_LYRICS_BOX = "\u00A9lyr"
    private const val AUDIO_SAMPLE_ENTRY_BYTES = 28
    private const val ALAC_CONFIG_BYTES = 24
    private const val MAX_PLAUSIBLE_SAMPLE_RATE = 768_000
    private const val MAX_PLAUSIBLE_BIT_DEPTH = 64
    private val META_CHILD_TYPES = setOf("hdlr", "ilst", "keys", "free", "skip")

    fun read(input: InputStream, fileLength: Long = -1L): AudioTags? = try {
        readInternal(input, fileLength)
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun readInternal(input: InputStream, fileLength: Long): AudioTags? {
        val state = Mp4State()
        parseContainer(
            input = input,
            limitBytes = Long.MAX_VALUE,
            startOffset = 0L,
            depth = 0,
            parentType = null,
            fileLength = fileLength,
            state = state
        )
        val foundUsefulData = state.audioStartOffset != null ||
            state.format != null ||
            state.sampleRate > 0 ||
            state.bitDepth > 0 ||
            state.bitRate > 0 ||
            state.hasArtwork ||
            state.lyrics != null
        if (!foundUsefulData) return null
        return AudioTags(
            lyrics = state.lyrics,
            hasArtwork = state.hasArtwork,
            sampleRate = state.sampleRate,
            bitDepth = state.bitDepth,
            bitRate = state.bitRate,
            format = state.format ?: "M4A",
            audioStartOffset = state.audioStartOffset ?: 0L,
            audioEndOffset = state.audioEndOffset
                ?: if (fileLength > 0L) fileLength else null
        )
    }

    private fun parseContainer(
        input: InputStream,
        limitBytes: Long,
        startOffset: Long,
        depth: Int,
        parentType: String?,
        fileLength: Long,
        state: Mp4State
    ): Boolean {
        var offset = startOffset
        var remaining = limitBytes
        while (remaining >= 8L && state.boxesVisited < MAX_TOTAL_BOXES) {
            val header = ByteStreams.readUpTo(input, 8)
            if (header.size < 8) return true
            state.boxesVisited++
            val rawSize = ByteOps.readIntBE(header, 0).toLong() and 0xFFFFFFFFL
            val type = String(header, 4, 4, StandardCharsets.ISO_8859_1)
            var headerSize = 8L
            var boxSize = rawSize
            if (rawSize == 1L) {
                if (remaining < 16L) return false
                val large = ByteStreams.readUpTo(input, 8)
                if (large.size < 8) return true
                boxSize = ByteOps.readLongBE(large, 0)
                headerSize = 16L
            } else if (rawSize == 0L) {
                if (depth == 0) {
                    if (type == "mdat") {
                        val payloadStart = offset + headerSize
                        if (state.audioStartOffset == null && fileLength > payloadStart) {
                            state.audioStartOffset = payloadStart
                            state.audioEndOffset = fileLength
                        }
                    }
                    return true
                }
                boxSize = remaining
            }
            if (boxSize < headerSize || boxSize > remaining) return false
            if (offset > Long.MAX_VALUE - boxSize) return false
            val payloadStart = offset + headerSize
            val payloadSize = boxSize - headerSize
            offset += boxSize
            remaining -= boxSize

            val shouldContinue = handleBox(
                input = input,
                parentType = parentType,
                type = type,
                payloadStart = payloadStart,
                payloadSize = payloadSize,
                depth = depth,
                fileLength = fileLength,
                state = state
            )
            if (!shouldContinue) return false
        }
        if (limitBytes != Long.MAX_VALUE && remaining > 0L) {
            return ByteStreams.skipFully(input, remaining) == remaining
        }
        return true
    }

    private fun handleBox(
        input: InputStream,
        parentType: String?,
        type: String,
        payloadStart: Long,
        payloadSize: Long,
        depth: Int,
        fileLength: Long,
        state: Mp4State
    ): Boolean = when (parentType) {
        null -> when (type) {
            "mdat" -> {
                if (state.audioStartOffset == null && payloadSize > 0L) {
                    state.audioStartOffset = payloadStart
                    state.audioEndOffset = payloadStart + payloadSize
                }
                ByteStreams.skipFully(input, payloadSize) == payloadSize
            }
            "moov" -> descendOrSkip(
                input,
                payloadStart,
                payloadSize,
                depth,
                type,
                fileLength,
                state
            )
            else -> ByteStreams.skipFully(input, payloadSize) == payloadSize
        }
        "moov" -> when (type) {
            "trak", "udta" ->
                descendOrSkip(input, payloadStart, payloadSize, depth, type, fileLength, state)
            else -> ByteStreams.skipFully(input, payloadSize) == payloadSize
        }
        "trak" -> when (type) {
            "mdia" -> descendOrSkip(
                input,
                payloadStart,
                payloadSize,
                depth,
                type,
                fileLength,
                state
            )
            else -> ByteStreams.skipFully(input, payloadSize) == payloadSize
        }
        "mdia" -> when (type) {
            "minf" -> descendOrSkip(
                input,
                payloadStart,
                payloadSize,
                depth,
                type,
                fileLength,
                state
            )
            else -> ByteStreams.skipFully(input, payloadSize) == payloadSize
        }
        "minf" -> when (type) {
            "stbl" -> descendOrSkip(
                input,
                payloadStart,
                payloadSize,
                depth,
                type,
                fileLength,
                state
            )
            else -> ByteStreams.skipFully(input, payloadSize) == payloadSize
        }
        "stbl" -> when (type) {
            "stsd" -> {
                if (payloadSize in 8L..MAX_STSD_BYTES.toLong()) {
                    val data = ByteStreams.readUpTo(input, payloadSize.toInt())
                    parseStsd(data, depth + 1, state)
                    data.size.toLong() == payloadSize
                } else {
                    ByteStreams.skipFully(input, payloadSize) == payloadSize
                }
            }
            else -> ByteStreams.skipFully(input, payloadSize) == payloadSize
        }
        "udta" -> when (type) {
            "meta" -> if (depth < MAX_DEPTH) {
                parseMetaBox(input, payloadStart, payloadSize, depth + 1, fileLength, state)
            } else {
                ByteStreams.skipFully(input, payloadSize) == payloadSize
            }
            else -> ByteStreams.skipFully(input, payloadSize) == payloadSize
        }
        "meta" -> when (type) {
            "ilst" -> descendOrSkip(
                input,
                payloadStart,
                payloadSize,
                depth,
                type,
                fileLength,
                state
            )
            else -> ByteStreams.skipFully(input, payloadSize) == payloadSize
        }
        "ilst" -> when (type) {
            "covr" -> {
                if (payloadSize > 0L) {
                    state.hasArtwork = true
                }
                ByteStreams.skipFully(input, payloadSize) == payloadSize
            }
            ILST_LYRICS_BOX -> {
                if (payloadSize in 16L..MAX_LYRICS_BYTES.toLong()) {
                    val data = ByteStreams.readUpTo(input, payloadSize.toInt())
                    parseIlstLyricsBox(data, state)
                    data.size.toLong() == payloadSize
                } else {
                    ByteStreams.skipFully(input, payloadSize) == payloadSize
                }
            }
            else -> ByteStreams.skipFully(input, payloadSize) == payloadSize
        }
        else -> ByteStreams.skipFully(input, payloadSize) == payloadSize
    }

    private fun descendOrSkip(
        input: InputStream,
        payloadStart: Long,
        payloadSize: Long,
        depth: Int,
        type: String,
        fileLength: Long,
        state: Mp4State
    ): Boolean = if (depth < MAX_DEPTH) {
        parseContainer(
            input = input,
            limitBytes = payloadSize,
            startOffset = payloadStart,
            depth = depth + 1,
            parentType = type,
            fileLength = fileLength,
            state = state
        )
    } else {
        ByteStreams.skipFully(input, payloadSize) == payloadSize
    }

    private fun parseMetaBox(
        input: InputStream,
        payloadStart: Long,
        payloadSize: Long,
        depth: Int,
        fileLength: Long,
        state: Mp4State
    ): Boolean {
        if (payloadSize < 8L) {
            return ByteStreams.skipFully(input, payloadSize) == payloadSize
        }
        val prefix = ByteStreams.readUpTo(input, 8)
        if (prefix.size < 8) return false
        val maybeType = String(prefix, 4, 4, StandardCharsets.ISO_8859_1)
        return if (maybeType in META_CHILD_TYPES) {
            parseContainer(
                input = SmallPrefixedInputStream(prefix, input),
                limitBytes = payloadSize,
                startOffset = payloadStart,
                depth = depth,
                parentType = "meta",
                fileLength = fileLength,
                state = state
            )
        } else {
            val childPrefix = prefix.copyOfRange(4, 8)
            parseContainer(
                input = SmallPrefixedInputStream(childPrefix, input),
                limitBytes = payloadSize - 4L,
                startOffset = payloadStart + 4L,
                depth = depth,
                parentType = "meta",
                fileLength = fileLength,
                state = state
            )
        }
    }

    private fun parseStsd(data: ByteArray, depth: Int, state: Mp4State) {
        if (data.size < 8) return
        val entryCountRaw = ByteOps.readIntBE(data, 4).toLong() and 0xFFFFFFFFL
        val entryCount = minOf(entryCountRaw, MAX_STSD_ENTRIES.toLong()).toInt()
        var pos = 8
        repeat(entryCount) {
            if (pos + 8 > data.size || state.boxesVisited >= MAX_TOTAL_BOXES) return
            state.boxesVisited++
            val entrySize = ByteOps.readIntBE(data, pos).toLong() and 0xFFFFFFFFL
            val entryType = String(data, pos + 4, 4, StandardCharsets.ISO_8859_1)
            if (entrySize < 8L || entrySize > (data.size - pos).toLong()) return
            val entryEnd = pos + entrySize.toInt()
            val entryPayloadStart = pos + 8
            when (entryType) {
                "alac" -> {
                    state.format = "ALAC"
                    if (entryPayloadStart + AUDIO_SAMPLE_ENTRY_BYTES <= entryEnd) {
                        val qtVersion = ByteOps.readShortBE(data, entryPayloadStart + 8)
                        val extraBytes = when (qtVersion) {
                            1 -> 16
                            2 -> 36
                            else -> 0
                        }
                        val childrenStart =
                            entryPayloadStart + AUDIO_SAMPLE_ENTRY_BYTES + extraBytes
                        if (childrenStart < entryEnd) {
                            parseAlacChildBoxes(
                                data = data,
                                start = childrenStart,
                                end = entryEnd,
                                depth = depth + 1,
                                state = state
                            )
                        }
                    }
                }
                "mp4a" -> {
                    if (state.format != "ALAC") {
                        state.format = "M4A"
                        if (entryPayloadStart + AUDIO_SAMPLE_ENTRY_BYTES <= entryEnd &&
                            state.sampleRate <= 0
                        ) {
                            val sr = ByteOps.readIntBE(data, entryPayloadStart + 24) ushr 16
                            if (sr in 1..MAX_PLAUSIBLE_SAMPLE_RATE) {
                                state.sampleRate = sr
                            }
                        }
                    }
                }
            }
            pos = entryEnd
        }
    }

    private fun parseAlacChildBoxes(
        data: ByteArray,
        start: Int,
        end: Int,
        depth: Int,
        state: Mp4State
    ) {
        if (depth > MAX_DEPTH) return
        var pos = start
        while (pos + 8 <= end && state.boxesVisited < MAX_TOTAL_BOXES) {
            state.boxesVisited++
            val boxSize = ByteOps.readIntBE(data, pos).toLong() and 0xFFFFFFFFL
            val type = String(data, pos + 4, 4, StandardCharsets.ISO_8859_1)
            if (boxSize < 8L || boxSize > (end - pos).toLong()) break
            val boxEnd = pos + boxSize.toInt()
            val payloadStart = pos + 8
            when (type) {
                "alac" -> {
                    val configOffset = payloadStart + 4
                    if (configOffset + ALAC_CONFIG_BYTES <= boxEnd) {
                        val depthBits = data[configOffset + 5].toInt() and 0xFF
                        if (depthBits in 1..MAX_PLAUSIBLE_BIT_DEPTH) {
                            state.bitDepth = depthBits
                        }
                        val avgBitRate = ByteOps.readIntBE(data, configOffset + 16)
                        if (avgBitRate > 0) {
                            state.bitRate = avgBitRate
                        }
                        val sr = ByteOps.readIntBE(data, configOffset + 20)
                        if (sr in 1..MAX_PLAUSIBLE_SAMPLE_RATE) {
                            state.sampleRate = sr
                        }
                    }
                }
                "wave" -> parseAlacChildBoxes(data, payloadStart, boxEnd, depth + 1, state)
            }
            pos = boxEnd
        }
    }

    private fun parseIlstLyricsBox(data: ByteArray, state: Mp4State) {
        if (state.lyrics != null || data.size < 16) return
        var pos = 0
        while (pos + 8 <= data.size && state.boxesVisited < MAX_TOTAL_BOXES) {
            state.boxesVisited++
            val boxSize = ByteOps.readIntBE(data, pos).toLong() and 0xFFFFFFFFL
            val boxType = String(data, pos + 4, 4, StandardCharsets.ISO_8859_1)
            if (boxSize < 8L || boxSize > (data.size - pos).toLong()) break
            val boxEnd = pos + boxSize.toInt()
            if (boxType == "data" && boxSize >= 16L) {
                val typeIndicator = ByteOps.readIntBE(data, pos + 8)
                val textStart = pos + 16
                if (textStart < boxEnd) {
                    val textBytes = data.copyOfRange(textStart, boxEnd)
                    val decoded = when (typeIndicator) {
                        1 -> String(textBytes, StandardCharsets.UTF_8).removePrefix("\uFEFF")
                        2 -> String(textBytes, StandardCharsets.UTF_16).removePrefix("\uFEFF")
                        0, 3, 4, 5, 6, 7 -> SafeCharsetDecoder.decode(textBytes)
                        else -> null
                    }?.trim()?.takeIf { it.isNotEmpty() }
                    if (decoded != null) {
                        state.lyrics = decoded
                        return
                    }
                }
            }
            pos = boxEnd
        }
    }

    private class Mp4State {
        var boxesVisited: Int = 0
        var audioStartOffset: Long? = null
        var audioEndOffset: Long? = null
        var format: String? = null
        var sampleRate: Int = 0
        var bitDepth: Int = 0
        var bitRate: Int = 0
        var hasArtwork: Boolean = false
        var lyrics: String? = null
    }

    private class SmallPrefixedInputStream(
        private val prefix: ByteArray,
        private val delegate: InputStream
    ) : InputStream() {
        private var position = 0

        override fun read(): Int {
            if (position < prefix.size) return prefix[position++].toInt() and 0xFF
            return delegate.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (position < prefix.size) {
                val count = minOf(len, prefix.size - position)
                System.arraycopy(prefix, position, b, off, count)
                position += count
                return count
            }
            return delegate.read(b, off, len)
        }

        override fun skip(n: Long): Long {
            if (n <= 0L) return 0L
            val remainingPrefix = (prefix.size - position).toLong()
            if (remainingPrefix <= 0L) return delegate.skip(n)
            val fromPrefix = minOf(n, remainingPrefix)
            position += fromPrefix.toInt()
            val rest = n - fromPrefix
            if (rest <= 0L) return fromPrefix
            return fromPrefix + delegate.skip(rest).coerceAtLeast(0L)
        }
    }
}
