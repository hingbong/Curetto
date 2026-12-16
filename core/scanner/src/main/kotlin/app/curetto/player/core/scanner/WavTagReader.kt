package app.curetto.player.core.scanner

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin RIFF/WAVE chunk walker.
 *
 * Reads `fmt ` (sample rate, bit depth, channels, byte rate), `data` (location and size used for
 * duration and fingerprint slicing), optional `LIST/INFO` text fields and an optional
 * `id3 ` chunk (delegated to [Id3v2TagReader]). The `data` payload is skipped, never buffered.
 */
object WavTagReader {
    private const val MAX_FMT_BYTES = 64
    private const val MAX_LIST_BYTES = 1024 * 1024
    private const val MAX_ID3_CHUNK_BYTES = 8 * 1024 * 1024

    fun read(bytes: ByteArray): AudioTags? = read(ByteArrayInputStream(bytes), bytes.size.toLong())

    fun read(input: InputStream, fileLength: Long = -1L): AudioTags? = try {
        readInternal(input, fileLength)
    } catch (e: IOException) {
        null
    }

    private fun readInternal(input: InputStream, fileLength: Long): AudioTags? {
        val header = ByteStreams.readUpTo(input, 12)
        if (header.size < 12) return null
        if (!isTag(header, 0, "RIFF") || !isTag(header, 8, "WAVE")) return null
        var sampleRate = 0
        var channels = 0
        var bitsPerSample = 0
        var byteRate = 0
        var dataOffset = -1L
        var dataSize = 0L
        var listTitle: String? = null
        var listArtist: String? = null
        var listAlbum: String? = null
        var listGenre: String? = null
        var listYear: Int? = null
        var listTrack: Int? = null
        var id3Tags: AudioTags? = null
        var position = 12L
        while (true) {
            val chunkHeader = ByteStreams.readUpTo(input, 8)
            if (chunkHeader.size < 8) break
            val chunkId = String(chunkHeader, 0, 4, StandardCharsets.ISO_8859_1)
            val chunkSize = ByteOps.readIntLE(chunkHeader, 4).toLong() and 0xFFFFFFFFL
            position += 8L
            val payloadStart = position
            when (chunkId) {
                "fmt " -> {
                    if (chunkSize in 16L..MAX_FMT_BYTES.toLong()) {
                        val data = ByteStreams.readUpTo(input, chunkSize.toInt())
                        if (data.size >= 16) {
                            channels = ByteOps.readShortLE(data, 2)
                            sampleRate = ByteOps.readIntLE(data, 4)
                            byteRate = ByteOps.readIntLE(data, 8)
                            bitsPerSample = ByteOps.readShortLE(data, 14)
                        }
                        position += chunkSize
                    } else {
                        ByteStreams.skipFully(input, chunkSize)
                        position += chunkSize
                    }
                }
                "data" -> {
                    if (dataOffset < 0L) {
                        dataOffset = payloadStart
                        dataSize = chunkSize
                    }
                    ByteStreams.skipFully(input, chunkSize)
                    position += chunkSize
                }
                "LIST" -> {
                    if (chunkSize > MAX_LIST_BYTES.toLong()) {
                        ByteStreams.skipFully(input, chunkSize)
                        position += chunkSize
                    } else {
                        val data = ByteStreams.readUpTo(input, chunkSize.toInt())
                        val info = parseListInfo(data)
                        if (listTitle == null) listTitle = info.title
                        if (listArtist == null) listArtist = info.artist
                        if (listAlbum == null) listAlbum = info.album
                        if (listGenre == null) listGenre = info.genre
                        if (listYear == null) listYear = info.year
                        if (listTrack == null) listTrack = info.track
                        position += chunkSize
                    }
                }
                "id3 " -> {
                    if (chunkSize > MAX_ID3_CHUNK_BYTES.toLong()) {
                        ByteStreams.skipFully(input, chunkSize)
                        position += chunkSize
                    } else {
                        val data = ByteStreams.readUpTo(input, chunkSize.toInt())
                        id3Tags = Id3v2TagReader.read(data)
                        position += chunkSize
                    }
                }
                else -> {
                    ByteStreams.skipFully(input, chunkSize)
                    position += chunkSize
                }
            }
            if ((chunkSize and 1L) == 1L) {
                ByteStreams.skipFully(input, 1L)
                position += 1L
            }
        }
        val effectiveDataSize = when {
            dataOffset < 0L -> 0L
            fileLength > dataOffset -> minOf(dataSize, fileLength - dataOffset)
            else -> dataSize
        }
        val durationMs = when {
            byteRate > 0 && effectiveDataSize > 0L -> effectiveDataSize * 1000L / byteRate
            sampleRate > 0 && channels > 0 && bitsPerSample > 0 && effectiveDataSize > 0L ->
                effectiveDataSize * 8000L / (sampleRate.toLong() * channels * bitsPerSample)
            else -> 0L
        }
        val resolvedByteRate = if (byteRate >
            0
        ) {
            byteRate
        } else {
            sampleRate * channels * (bitsPerSample / 8)
        }
        val title = id3Tags?.title?.takeIf { it.isNotBlank() } ?: listTitle
        val album = id3Tags?.album?.takeIf { it.isNotBlank() } ?: listAlbum
        val artists = id3Tags?.artists?.takeIf { it.isNotEmpty() } ?: listOfNotNull(listArtist)
        val albumArtists = id3Tags?.albumArtists.orEmpty()
        val genres = id3Tags?.genres?.takeIf { it.isNotEmpty() } ?: listOfNotNull(listGenre)
        return AudioTags(
            title = title,
            album = album,
            artists = artists,
            albumArtists = albumArtists,
            genres = genres,
            year = id3Tags?.year ?: listYear,
            trackNumber = id3Tags?.trackNumber ?: listTrack,
            discNumber = id3Tags?.discNumber,
            titleSort = id3Tags?.titleSort,
            artistSort = id3Tags?.artistSort,
            lyrics = id3Tags?.lyrics,
            hasArtwork = id3Tags?.hasArtwork ?: false,
            durationMs = durationMs,
            sampleRate = sampleRate,
            bitDepth = bitsPerSample,
            bitRate = resolvedByteRate * 8,
            format = "WAV",
            audioStartOffset = if (dataOffset >= 0L) dataOffset else 0L,
            audioEndOffset = if (dataOffset >= 0L) dataOffset + effectiveDataSize else null
        )
    }

    private fun isTag(bytes: ByteArray, offset: Int, tag: String): Boolean =
        String(bytes, offset, 4, StandardCharsets.ISO_8859_1) == tag

    private fun parseListInfo(data: ByteArray): ListInfo {
        val info = ListInfo()
        if (data.size < 4 || !isTag(data, 0, "INFO")) return info
        var position = 4
        while (position + 8 <= data.size) {
            val id = String(data, position, 4, StandardCharsets.ISO_8859_1)
            val size = ByteOps.readIntLE(data, position + 4)
            position += 8
            if (size < 0 || position + size > data.size) break
            val text = decodeInfoText(data, position, size)
            position += size
            if ((size and 1) == 1) position++
            when (id) {
                "INAM" -> if (info.title == null) info.title = text
                "IART" -> if (info.artist == null) info.artist = text
                "IPRD" -> if (info.album == null) info.album = text
                "IGNR" -> if (info.genre == null) info.genre = text
                "ICRD" -> if (info.year == null) info.year = parseYear(text)
                "ITRK", "IPRT" -> if (info.track == null) info.track = parseLeadingInt(text)
            }
        }
        return info
    }

    private fun decodeInfoText(data: ByteArray, offset: Int, length: Int): String? =
        String(data, offset, length, StandardCharsets.UTF_8)
            .trimEnd('\u0000')
            .trim()
            .takeIf { it.isNotEmpty() }

    private class ListInfo {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var genre: String? = null
        var year: Int? = null
        var track: Int? = null
    }
}
