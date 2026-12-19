package app.curetto.player.core.scanner

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Selects the binary parser for an audio stream by magic bytes (then file extension) and returns
 * [AudioTags]. Containers without a dedicated parser (M4A/MP4, OGG/Opus, AAC, ...) still return
 * the audio byte range so [FingerprintGenerator] can hash the same frame slices and remain
 * deterministic. Duration for those formats comes from MediaStore by the caller.
 */
object TagExtractor {
    private const val MPEG_SCAN_BYTES = 16 * 1024
    private const val MAX_MP4_BOXES = 128
    private const val MAX_OGG_PAGES = 32

    fun extract(input: InputStream, fileName: String, fileLength: Long = -1L): AudioTags {
        val header = ByteStreams.readUpTo(input, 12)
        val stream = SequenceInputStream(ByteArrayInputStream(header), input)
        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val extensionFormat = formatForExtension(extension)
        val parsed: AudioTags? = when {
            startsWith(header, 0, "fLaC") -> FlacTagReader.read(stream, fileLength)
            startsWith(header, 0, "RIFF") && startsWith(header, 8, "WAVE") ->
                WavTagReader.read(stream, fileLength)
            startsWith(header, 0, "ID3") -> Id3v2TagReader.read(stream, fileLength)
            else -> null
        }
        if (parsed != null) {
            if (parsed.format != null) return parsed
            val resolvedFormat = extensionFormat ?: "MP3"
            var tags = parsed.copy(format = resolvedFormat)
            if (resolvedFormat == "MP3") {
                val info = findMpegInfo(stream)
                if (info != null) {
                    tags = tags.copy(
                        sampleRate = if (tags.sampleRate > 0) tags.sampleRate else info.sampleRate,
                        bitRate = if (tags.bitRate > 0) tags.bitRate else info.bitRate,
                        audioStartOffset = tags.audioStartOffset + info.offset
                    )
                }
            }
            return tags
        }
        var format = extensionFormat ?: detectFormatByMagic(header) ?: "UNKNOWN"
        var tags = AudioTags(
            format = format,
            audioStartOffset = 0L,
            audioEndOffset = if (fileLength > 0L) fileLength else null
        )
        when {
            format == "MP3" -> {
                val info = findMpegInfo(stream)
                if (info != null) {
                    tags = tags.copy(
                        sampleRate = info.sampleRate,
                        bitRate = info.bitRate,
                        audioStartOffset = info.offset
                    )
                }
            }
            isMp4Header(header) || format == "M4A" -> {
                format = "M4A"
                val range = findMp4AudioRange(stream)
                tags = if (range != null) {
                    tags.copy(
                        format = format,
                        audioStartOffset = range.first,
                        audioEndOffset = range.second
                    )
                } else {
                    tags.copy(format = format)
                }
            }
            isOggHeader(header) || format == "OGG" || format == "OPUS" -> {
                val range = findOggAudioRange(stream)
                tags = if (range != null) {
                    tags.copy(
                        audioStartOffset = range.first,
                        audioEndOffset = if (fileLength > 0L) fileLength else null
                    )
                } else {
                    tags
                }
            }
        }
        return tags
    }

    private fun formatForExtension(extension: String): String? = when (extension) {
        "flac" -> "FLAC"
        "mp3", "mpeg", "mpga", "mp2" -> "MP3"
        "wav", "wave" -> "WAV"
        "m4a", "m4b", "mp4", "m4p", "alac" -> "M4A"
        "ogg", "oga" -> "OGG"
        "opus" -> "OPUS"
        "aac" -> "AAC"
        "wma" -> "WMA"
        "aiff", "aif" -> "AIFF"
        "ape" -> "APE"
        "wv" -> "WV"
        "dsf" -> "DSF"
        else -> null
    }

    private fun detectFormatByMagic(header: ByteArray): String? = when {
        isMp4Header(header) -> "M4A"
        isOggHeader(header) -> "OGG"
        else -> null
    }

    private fun isMp4Header(header: ByteArray): Boolean =
        startsWith(header, 4, "ftyp") || startsWith(header, 4, "moov") ||
            startsWith(header, 4, "mdat")

    private fun isOggHeader(header: ByteArray): Boolean = startsWith(header, 0, "OggS")

    private fun startsWith(buffer: ByteArray, offset: Int, text: String): Boolean {
        if (offset + text.length > buffer.size) return false
        for (index in text.indices) {
            if (buffer[offset + index] != text[index].code.toByte()) return false
        }
        return true
    }

    private fun findMpegInfo(input: InputStream): MpegInfo? {
        val buffer = ByteStreams.readUpTo(input, MPEG_SCAN_BYTES)
        var index = 0
        while (index + 4 <= buffer.size) {
            val info = parseMpegHeader(buffer, index)
            if (info != null) return info
            index++
        }
        return null
    }

    private fun parseMpegHeader(buffer: ByteArray, index: Int): MpegInfo? {
        if ((buffer[index].toInt() and 0xFF) != 0xFF) return null
        val byte1 = buffer[index + 1].toInt() and 0xFF
        if ((byte1 and 0xE0) != 0xE0) return null
        val versionBits = (byte1 ushr 3) and 0x03
        if (versionBits == 1) return null
        val layerBits = (byte1 ushr 1) and 0x03
        if (layerBits == 0) return null
        val byte2 = buffer[index + 2].toInt() and 0xFF
        val bitrateIndex = (byte2 ushr 4) and 0x0F
        if (bitrateIndex == 0 || bitrateIndex == 15) return null
        val sampleRateIndex = (byte2 ushr 2) and 0x03
        if (sampleRateIndex == 3) return null
        val version = when (versionBits) {
            3 -> 1
            2 -> 2
            else -> 25
        }
        val layer = when (layerBits) {
            3 -> 1
            2 -> 2
            else -> 3
        }
        val table = bitrateTable(version, layer) ?: return null
        val kbps = table[bitrateIndex]
        if (kbps <= 0) return null
        val sampleRate = sampleRateTable(version)[sampleRateIndex]
        val padding = (byte2 ushr 1) and 0x01
        val frameLength = when {
            layer == 1 -> ((12 * kbps * 1000 / sampleRate) + padding) * 4
            layer == 3 && version != 1 -> (72 * kbps * 1000 / sampleRate) + padding
            else -> (144 * kbps * 1000 / sampleRate) + padding
        }
        val next = index + frameLength
        if (next + 4 <= buffer.size) {
            val nextSync = buffer[next].toInt() and 0xFF
            val nextByte1 = buffer[next + 1].toInt() and 0xFF
            if (nextSync != 0xFF || (nextByte1 and 0xE0) != 0xE0) return null
        }
        return MpegInfo(index.toLong(), sampleRate, kbps * 1000)
    }

    private fun bitrateTable(version: Int, layer: Int): IntArray? {
        if (version == 1) {
            return when (layer) {
                1 -> intArrayOf(
                    0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448
                )
                2 -> intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384)
                else -> intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
            }
        }
        return when (layer) {
            1 -> intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256)
            else -> intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        }
    }

    private fun sampleRateTable(version: Int): IntArray = when (version) {
        1 -> intArrayOf(44100, 48000, 32000)
        2 -> intArrayOf(22050, 24000, 16000)
        else -> intArrayOf(11025, 12000, 8000)
    }

    private fun findMp4AudioRange(input: InputStream): Pair<Long, Long>? {
        var offset = 0L
        repeat(MAX_MP4_BOXES) {
            val header = ByteStreams.readUpTo(input, 8)
            if (header.size < 8) return null
            val type = String(header, 4, 4, StandardCharsets.ISO_8859_1)
            var boxSize = ByteOps.readIntBE(header, 0).toLong() and 0xFFFFFFFFL
            var headerSize = 8L
            if (boxSize == 1L) {
                val large = ByteStreams.readUpTo(input, 8)
                if (large.size < 8) return null
                boxSize = ByteOps.readLongBE(large, 0)
                headerSize = 16L
            } else if (boxSize == 0L) {
                return null
            }
            if (boxSize < headerSize) return null
            val payloadStart = offset + headerSize
            val payloadSize = boxSize - headerSize
            if (type == "mdat") {
                if (payloadSize <= 0L) return null
                return payloadStart to (payloadStart + payloadSize)
            }
            val skipped = ByteStreams.skipFully(input, payloadSize)
            if (skipped < payloadSize) return null
            offset += boxSize
        }
        return null
    }

    private fun findOggAudioRange(input: InputStream): Pair<Long, Long>? {
        var offset = 0L
        repeat(MAX_OGG_PAGES) {
            val header = ByteStreams.readUpTo(input, 27)
            if (header.size < 27) return null
            if (!startsWith(header, 0, "OggS")) return null
            val granulePosition = ByteOps.readLongLE(header, 6)
            val segmentCount = header[26].toInt() and 0xFF
            val table = ByteStreams.readUpTo(input, segmentCount)
            if (table.size < segmentCount) return null
            var payloadSize = 0
            for (index in 0 until segmentCount) {
                payloadSize += table[index].toInt() and 0xFF
            }
            val payloadStart = offset + 27L + segmentCount.toLong()
            if (granulePosition > 0L) {
                return payloadStart to payloadStart
            }
            val skipped = ByteStreams.skipFully(input, payloadSize.toLong())
            if (skipped < payloadSize.toLong()) return null
            offset = payloadStart + payloadSize.toLong()
        }
        return null
    }

    private data class MpegInfo(val offset: Long, val sampleRate: Int, val bitRate: Int)
}
