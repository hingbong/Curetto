package app.curetto.player.core.scanner

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Pure-Kotlin reader for the native FLAC metadata block stream.
 *
 * Handles STREAMINFO (sample rate, bit depth, total samples and the 16-byte audio MD5),
 * VORBIS_COMMENT (multi-value ARTIST / ALBUMARTIST / GENRE and the usual sort/lyrics keys) and
 * PICTURE blocks (payload is skipped, only [AudioTags.hasArtwork] is recorded).
 */
object FlacTagReader {
    private const val BLOCK_STREAMINFO = 0
    private const val BLOCK_VORBIS_COMMENT = 4
    private const val BLOCK_PICTURE = 6
    private const val STREAMINFO_LENGTH = 34
    private const val MAX_VORBIS_COMMENT_BYTES = 8 * 1024 * 1024
    private val FLAC_MAGIC =
        byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte())

    fun read(bytes: ByteArray): AudioTags? = read(ByteArrayInputStream(bytes), bytes.size.toLong())

    fun read(input: InputStream, fileLength: Long = -1L): AudioTags? = try {
        readInternal(input, fileLength)
    } catch (e: IOException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun readInternal(input: InputStream, fileLength: Long): AudioTags? {
        val magic = ByteStreams.readUpTo(input, 4)
        if (magic.size < 4 || !magic.contentEquals(FLAC_MAGIC)) return null
        var offset = 4L
        var sampleRate = 0
        var bitDepth = 0
        var totalSamples = 0L
        var audioMd5: ByteArray? = null
        val fields = FlacTagFields()
        var last = false
        while (!last) {
            val header = ByteStreams.readUpTo(input, 4)
            if (header.size < 4) return null
            val headerByte = header[0].toInt() and 0xFF
            last = (headerByte and 0x80) != 0
            val blockType = headerByte and 0x7F
            val length = ByteOps.readInt24BE(header, 1)
            offset += 4L
            when (blockType) {
                BLOCK_STREAMINFO -> {
                    val data = ByteStreams.readUpTo(input, length)
                    if (data.size < STREAMINFO_LENGTH) return null
                    val packed = ByteOps.readLongBE(data, 10)
                    sampleRate = ((packed ushr 44) and 0xFFFFF).toInt()
                    bitDepth = (((packed ushr 36) and 0x1F).toInt()) + 1
                    totalSamples = packed and ((1L shl 36) - 1L)
                    audioMd5 = data.copyOfRange(18, 34)
                    offset += length
                }
                BLOCK_VORBIS_COMMENT -> {
                    if (length > MAX_VORBIS_COMMENT_BYTES) {
                        ByteStreams.skipFully(input, length.toLong())
                    } else {
                        val data = ByteStreams.readUpTo(input, length)
                        parseVorbisComment(data, fields)
                    }
                    offset += length
                }
                BLOCK_PICTURE -> {
                    if (length > 0) fields.hasArtwork = true
                    ByteStreams.skipFully(input, length.toLong())
                    offset += length
                }
                else -> {
                    ByteStreams.skipFully(input, length.toLong())
                    offset += length
                }
            }
        }
        val durationMs = if (sampleRate > 0 && totalSamples > 0L) {
            totalSamples * 1000L / sampleRate
        } else {
            0L
        }
        val bitRate = if (durationMs > 0L && fileLength > 0L) {
            (fileLength * 8L * 1000L / durationMs).toInt()
        } else {
            0
        }
        val md5 = audioMd5
        val fingerprint = if (md5 != null && md5.any { it != 0.toByte() }) {
            "flac_md5:" + ByteOps.toHex(md5)
        } else {
            null
        }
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
            lyrics = fields.lyrics,
            hasArtwork = fields.hasArtwork,
            durationMs = durationMs,
            sampleRate = sampleRate,
            bitDepth = bitDepth,
            bitRate = bitRate,
            fingerprint = fingerprint,
            format = "FLAC",
            audioStartOffset = offset,
            audioEndOffset = if (fileLength > 0L) fileLength else null
        )
    }

    private fun parseVorbisComment(data: ByteArray, fields: FlacTagFields) {
        var position = 0
        if (position + 4 > data.size) return
        val vendorLength = ByteOps.readIntLE(data, position)
        position += 4
        if (vendorLength < 0 || position + vendorLength > data.size) return
        position += vendorLength
        if (position + 4 > data.size) return
        val commentCount = ByteOps.readIntLE(data, position)
        position += 4
        if (commentCount < 0) return
        var parsed = 0
        while (parsed < commentCount && position + 4 <= data.size) {
            val length = ByteOps.readIntLE(data, position)
            position += 4
            if (length < 0 || position + length > data.size) break
            val entry = String(data, position, length, StandardCharsets.UTF_8)
            position += length
            parsed++
            val separator = entry.indexOf('=')
            if (separator <= 0) continue
            val key = entry.substring(0, separator).trim().uppercase(Locale.ROOT)
            val value = entry.substring(separator + 1).trim()
            if (value.isEmpty()) continue
            when (key) {
                "TITLE" -> if (fields.title == null) fields.title = value
                "ALBUM" -> if (fields.album == null) fields.album = value
                "ARTIST" -> fields.artists += value
                "ALBUMARTIST", "ALBUM ARTIST" -> fields.albumArtists += value
                "GENRE" -> fields.genres += value
                "DATE", "YEAR" -> if (fields.year == null) fields.year = parseYear(value)
                "TRACKNUMBER" -> if (fields.trackNumber ==
                    null
                ) {
                    fields.trackNumber = parseLeadingInt(value)
                }
                "DISCNUMBER" -> if (fields.discNumber ==
                    null
                ) {
                    fields.discNumber = parseLeadingInt(value)
                }
                "TITLESORT", "TSOT", "TITLE_SORT" ->
                    if (fields.titleSort == null) fields.titleSort = value
                "ARTISTSORT", "TSOP", "ARTIST_SORT" ->
                    if (fields.artistSort == null) fields.artistSort = value
                "LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS" ->
                    if (fields.lyrics == null) fields.lyrics = value
            }
        }
    }

    private class FlacTagFields {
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
        var lyrics: String? = null
        var hasArtwork: Boolean = false
    }
}
