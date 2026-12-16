package app.curetto.player.core.scanner

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin ID3v2.3 / ID3v2.4 tag reader.
 *
 * Only the tag body is decoded; the audio frames that follow are never read. The returned
 * [AudioTags.audioStartOffset] points at the first byte after the tag (and footer, if any).
 * APIC frames only flip [AudioTags.hasArtwork] so huge embedded cover art never gets copied into
 * memory.
 */
object Id3v2TagReader {
    private const val HEADER_SIZE = 10
    private const val FRAME_HEADER_SIZE = 10
    private const val MAX_TAG_BYTES = 32 * 1024 * 1024

    fun read(bytes: ByteArray): AudioTags? = read(ByteArrayInputStream(bytes), bytes.size.toLong())

    fun read(input: InputStream, fileLength: Long = -1L): AudioTags? = try {
        readInternal(input, fileLength)
    } catch (e: IOException) {
        null
    }

    private fun readInternal(input: InputStream, fileLength: Long): AudioTags? {
        val header = ByteStreams.readUpTo(input, HEADER_SIZE)
        if (header.size < HEADER_SIZE) return null
        if (header[0] != 'I'.code.toByte() ||
            header[1] != 'D'.code.toByte() ||
            header[2] != '3'.code.toByte()
        ) {
            return null
        }
        val major = header[3].toInt() and 0xFF
        val flags = header[5].toInt() and 0xFF
        val tagSize = ByteOps.synchsafeToInt(header, 6)
        val hasFooter = major == 4 && (flags and 0x10) != 0
        val footerSize = if (hasFooter) 10 else 0
        val audioStart = HEADER_SIZE.toLong() + tagSize.toLong() + footerSize.toLong()
        if (tagSize < 0 || tagSize > MAX_TAG_BYTES) {
            return AudioTags(audioStartOffset = audioStart)
        }
        val bodyBytes = ByteStreams.readUpTo(input, tagSize)
        if (hasFooter) ByteStreams.skipFully(input, 10L)
        if (major != 3 && major != 4) {
            return AudioTags(audioStartOffset = audioStart)
        }
        val unsynchronised = (flags and 0x80) != 0
        val body = if (unsynchronised) deUnsync(bodyBytes) else bodyBytes
        val fields = Id3TagFields()
        parseFrames(body, major, flags, fields)
        return AudioTags(
            title = fields.title,
            album = fields.album,
            artists = fields.artists.toList(),
            albumArtists = fields.albumArtists.toList(),
            genres = fields.genres.toList(),
            year = fields.year,
            trackNumber = fields.trackNumber,
            discNumber = fields.discNumber,
            titleSort = fields.titleSort,
            artistSort = fields.artistSort,
            contentGroup = fields.contentGroup,
            lyrics = fields.lyrics,
            hasArtwork = fields.hasArtwork,
            audioStartOffset = audioStart,
            audioEndOffset = if (fileLength > 0L) fileLength else null
        )
    }

    private fun parseFrames(body: ByteArray, major: Int, flags: Int, fields: Id3TagFields) {
        var position = 0
        if ((flags and 0x40) != 0) {
            if (position + 4 > body.size) return
            if (major == 3) {
                val extendedSize = ByteOps.readIntBE(body, position)
                if (extendedSize < 0) return
                position += 4 + extendedSize
            } else {
                val extendedSize = ByteOps.synchsafeToInt(body, position)
                if (extendedSize < 4) return
                position += extendedSize
            }
        }
        while (position + FRAME_HEADER_SIZE <= body.size) {
            if (body[position] == 0.toByte()) break
            val id = String(body, position, 4, StandardCharsets.ISO_8859_1)
            if (!id.all { it in 'A'..'Z' || it in '0'..'9' }) break
            val rawSize = ByteOps.readIntBE(body, position + 4)
            var frameSize = if (major == 4) ByteOps.synchsafeToInt(body, position + 4) else rawSize
            if (major == 4 &&
                (frameSize < 0 || position + FRAME_HEADER_SIZE + frameSize > body.size)
            ) {
                val plainCandidate = rawSize
                if (plainCandidate in 0..(body.size - position - FRAME_HEADER_SIZE)) {
                    frameSize = plainCandidate
                }
            }
            val frameStart = position + FRAME_HEADER_SIZE
            val frameEnd = frameStart + frameSize
            if (frameSize < 0 || frameEnd > body.size) break
            var dataStart = frameStart
            var usable = true
            if (major == 4) {
                val formatFlags = body[position + 9].toInt() and 0xFF
                if ((formatFlags and 0x04) != 0 || (formatFlags and 0x08) != 0) {
                    usable = false
                } else {
                    if ((formatFlags and 0x40) != 0) dataStart += 1
                    if ((formatFlags and 0x01) != 0) dataStart += 4
                }
                if (usable && dataStart <= frameEnd) {
                    var data = body.copyOfRange(dataStart, frameEnd)
                    if ((formatFlags and 0x02) != 0) data = deUnsync(data)
                    handleFrame(id, data, fields)
                }
            } else {
                val formatFlags = body[position + 9].toInt() and 0xFF
                if ((formatFlags and 0x80) != 0 || (formatFlags and 0x40) != 0) {
                    usable = false
                } else if ((formatFlags and 0x20) != 0) {
                    dataStart += 1
                }
                if (usable && dataStart <= frameEnd) {
                    handleFrame(id, body.copyOfRange(dataStart, frameEnd), fields)
                }
            }
            position = frameEnd
        }
    }

    private fun handleFrame(id: String, data: ByteArray, fields: Id3TagFields) {
        when (id) {
            "TIT2" -> if (fields.title == null) {
                fields.title = decodeTextFrame(data).firstOrNull()?.takeIf { it.isNotBlank() }
            }
            "TPE1" -> fields.artists += decodeTextFrame(data).filter { it.isNotBlank() }
            "TPE2" -> fields.albumArtists += decodeTextFrame(data).filter { it.isNotBlank() }
            "TALB" -> if (fields.album == null) {
                fields.album = decodeTextFrame(data).firstOrNull()?.takeIf { it.isNotBlank() }
            }
            "TDRC", "TYER" -> if (fields.year == null) {
                fields.year = parseYear(decodeTextFrame(data).firstOrNull())
            }
            "TRCK" -> if (fields.trackNumber == null) {
                fields.trackNumber = parseLeadingInt(decodeTextFrame(data).firstOrNull())
            }
            "TPOS" -> if (fields.discNumber == null) {
                fields.discNumber = parseLeadingInt(decodeTextFrame(data).firstOrNull())
            }
            "TCON" -> fields.genres += decodeTextFrame(data).filter { it.isNotBlank() }
            "TSOT" -> if (fields.titleSort == null) {
                fields.titleSort = decodeTextFrame(data).firstOrNull()?.takeIf { it.isNotBlank() }
            }
            "TSOP" -> if (fields.artistSort == null) {
                fields.artistSort = decodeTextFrame(data).firstOrNull()?.takeIf { it.isNotBlank() }
            }
            "TIT1" -> if (fields.contentGroup == null) {
                fields.contentGroup =
                    decodeTextFrame(data).firstOrNull()?.takeIf { it.isNotBlank() }
            }
            "USLT" -> if (fields.lyrics == null) {
                fields.lyrics = decodeLyricsFrame(data)
            }
            "APIC" -> if (data.isNotEmpty()) fields.hasArtwork = true
        }
    }

    private fun decodeTextFrame(data: ByteArray): List<String> {
        if (data.isEmpty()) return emptyList()
        val encoding = data[0].toInt() and 0xFF
        val body = data.copyOfRange(1, data.size)
        val decoded = decodeBody(body, encoding)
        return decoded.split('\u0000')
            .map { it.trim().trim('\uFEFF') }
            .filter { it.isNotEmpty() }
    }

    private fun decodeLyricsFrame(data: ByteArray): String? {
        if (data.size < 5) return null
        val encoding = data[0].toInt() and 0xFF
        val headerEnd = 4
        val terminator = findTerminator(data, headerEnd, encoding) ?: return null
        val textStart = if (usesDoubleByteTerminator(encoding)) terminator + 2 else terminator + 1
        if (textStart >= data.size) return null
        return decodeBody(data.copyOfRange(textStart, data.size), encoding)
            .trimEnd('\u0000')
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    private fun decodeBody(body: ByteArray, encoding: Int): String = when (encoding) {
        1 -> if (SafeCharsetDecoder.hasUtf16Bom(body)) {
            SafeCharsetDecoder.decode(body)
        } else {
            String(body, StandardCharsets.UTF_16)
        }
        2 -> String(body, StandardCharsets.UTF_16BE)
        3 -> SafeCharsetDecoder.decode(body)
        else -> SafeCharsetDecoder.decode(body)
    }

    private fun findTerminator(data: ByteArray, start: Int, encoding: Int): Int? {
        if (usesDoubleByteTerminator(encoding)) {
            var index = start
            while (index + 1 < data.size) {
                if (data[index] == 0.toByte() && data[index + 1] == 0.toByte()) return index
                index += 2
            }
            return null
        }
        for (index in start until data.size) {
            if (data[index] == 0.toByte()) return index
        }
        return null
    }

    private fun usesDoubleByteTerminator(encoding: Int): Boolean = encoding == 1 || encoding == 2

    private fun deUnsync(data: ByteArray): ByteArray {
        val output = ByteArray(data.size)
        var write = 0
        var index = 0
        while (index < data.size) {
            val value = data[index]
            output[write++] = value
            if ((value.toInt() and 0xFF) == 0xFF && index + 1 < data.size &&
                data[index + 1] == 0.toByte()
            ) {
                index += 2
            } else {
                index++
            }
        }
        return output.copyOf(write)
    }

    private class Id3TagFields {
        var title: String? = null
        var album: String? = null
        val artists = mutableListOf<String>()
        val albumArtists = mutableListOf<String>()
        val genres = mutableListOf<String>()
        var year: Int? = null
        var trackNumber: Int? = null
        var discNumber: Int? = null
        var titleSort: String? = null
        var artistSort: String? = null
        var contentGroup: String? = null
        var lyrics: String? = null
        var hasArtwork: Boolean = false
    }
}
