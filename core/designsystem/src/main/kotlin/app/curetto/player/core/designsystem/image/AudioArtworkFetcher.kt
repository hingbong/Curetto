package app.curetto.player.core.designsystem.image

import android.content.Context
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import androidx.core.net.toUri
import app.curetto.player.core.model.SafTreeUriProvider
import app.curetto.player.core.model.SiblingArtworkResolver
import coil3.Image
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.request.allowHardware
import coil3.size.Dimension
import coil3.size.Scale
import java.nio.ByteBuffer
import java.util.LinkedHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Decodes cover art from an audio file without holding the original image in memory longer than
 * necessary. The embedded PICTURE/APIC block is read with [MediaMetadataRetriever], decoded with
 * platform [ImageDecoder] and downsampled straight to the requested target size.
 *
 * When the audio file has no embedded picture, an optional [AudioArtwork.fallbackContentUri] is
 * tried and finally a sibling image file (cover.jpg, folder.png, ...) in the same folder.
 */
class AudioArtworkFetcher private constructor(
    private val context: Context,
    private val data: AudioArtwork,
    private val options: Options,
    private val fallbackUri: String?,
    private val siblingArtworkResolver: SiblingArtworkResolver
) : Fetcher {

    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        fetchGate.withPermit {
            val target = TargetSize.from(options)
            val audioUri = data.contentUri?.trim()?.takeIf { it.isNotEmpty() }
            val directFallback = fallbackUri?.takeIf { it.isNotBlank() }
            val useNegativeCache = audioUri != null && directFallback == null

            if (audioUri != null && useNegativeCache && isNegativeCached(audioUri)) {
                return@withPermit null
            }

            if (audioUri != null) {
                val embedded = try {
                    readEmbeddedPicture(context, audioUri)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                currentCoroutineContext().ensureActive()
                val decoded = embedded?.let {
                    decodeBytes(it, target, options.scale, options.allowHardware)
                }
                currentCoroutineContext().ensureActive()
                if (decoded != null) {
                    if (useNegativeCache) clearNegativeArtwork(audioUri)
                    return@withPermit ImageFetchResult(
                        decoded.image,
                        isSampled = decoded.isSampled,
                        dataSource = DataSource.DISK
                    )
                }
            }

            if (directFallback != null) {
                val decoded = decodeUri(
                    directFallback,
                    target,
                    options.scale,
                    options.allowHardware
                )
                currentCoroutineContext().ensureActive()
                if (decoded != null) {
                    return@withPermit ImageFetchResult(
                        decoded.image,
                        isSampled = decoded.isSampled,
                        dataSource = DataSource.DISK
                    )
                }
            }

            if (audioUri != null) {
                val decoded = try {
                    siblingArtworkResolver.decodeSiblingArtwork(audioUri) { uri ->
                        decodeUri(uri, target, options.scale, options.allowHardware)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                currentCoroutineContext().ensureActive()
                if (decoded != null) {
                    if (useNegativeCache) clearNegativeArtwork(audioUri)
                    return@withPermit ImageFetchResult(
                        decoded.image,
                        isSampled = decoded.isSampled,
                        dataSource = DataSource.DISK
                    )
                }
            }

            if (audioUri != null && useNegativeCache) {
                cacheNegativeArtwork(audioUri)
            }

            null
        }
    }

    private fun decodeBytes(
        bytes: ByteArray,
        target: TargetSize,
        scaleMode: Scale,
        allowHardware: Boolean
    ): DecodedArtwork? = try {
        decodeSource(
            ImageDecoder.createSource(ByteBuffer.wrap(bytes)),
            target,
            scaleMode,
            allowHardware
        )
    } catch (_: Exception) {
        null
    }

    private fun decodeUri(
        uriString: String,
        target: TargetSize,
        scaleMode: Scale,
        allowHardware: Boolean
    ): DecodedArtwork? = try {
        val uri = uriString.toUri()
        decodeSource(
            ImageDecoder.createSource(context.contentResolver, uri),
            target,
            scaleMode,
            allowHardware
        )
    } catch (_: Exception) {
        null
    }

    private fun decodeSource(
        source: ImageDecoder.Source,
        target: TargetSize,
        scaleMode: Scale,
        allowHardware: Boolean
    ): DecodedArtwork? = try {
        var sampled = false
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = if (allowHardware) {
                ImageDecoder.ALLOCATOR_HARDWARE
            } else {
                ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val size = fitWithin(info.size.width, info.size.height, target, scaleMode)
            if (size != null) {
                decoder.setTargetSize(size.first, size.second)
                sampled = true
            }
        }
        DecodedArtwork(bitmap.asImage(), sampled)
    } catch (_: Exception) {
        null
    }

    private class DecodedArtwork(val image: Image, val isSampled: Boolean)

    class Factory(
        private val context: Context,
        private val safTreeUriProvider: SafTreeUriProvider? = null
    ) : Fetcher.Factory<AudioArtwork> {
        private val appContext: Context = context.applicationContext
        private val siblingArtworkResolver: SiblingArtworkResolver =
            AndroidSiblingArtworkResolver(appContext, safTreeUriProvider)

        override fun create(
            data: AudioArtwork,
            options: Options,
            imageLoader: ImageLoader
        ): Fetcher? {
            if (!data.isUsable) return null
            val fallback = data.fallbackContentUri?.trim()?.takeIf { it.isNotEmpty() }
            return AudioArtworkFetcher(
                context = appContext,
                data = data,
                options = options,
                fallbackUri = fallback,
                siblingArtworkResolver = siblingArtworkResolver
            )
        }
    }

    internal data class TargetSize(val width: Int?, val height: Int?) {
        companion object {
            fun from(options: Options): TargetSize = TargetSize(
                width = (options.size.width as? Dimension.Pixels)?.px?.takeIf { it > 0 },
                height = (options.size.height as? Dimension.Pixels)?.px?.takeIf { it > 0 }
            )
        }
    }

    companion object {
        /** Hard cap used when the request does not pin a dimension; keeps memory bounded. */
        const val MAX_ARTWORK_SIZE = 1024

        /** Sanity upper bound for embedded picture blobs before decoding into a Bitmap. */
        internal const val MAX_EMBEDDED_PICTURE_BYTES = 24 * 1024 * 1024

        /**
         * How many fetches may materialise an embedded picture at once. Each in-flight fetch
         * holds the full picture, so a fast fling must not be able to pile several up.
         */
        private const val MAX_CONCURRENT_FETCHES = 3

        /** Upper bound for the negative artwork cache so missing lookups cannot grow unbounded. */
        private const val MAX_NEGATIVE_CACHE_ENTRIES = 256

        /** How long a missing artwork lookup stays cached before it is retried. */
        private const val NEGATIVE_CACHE_TTL_MS = 5 * 60_000L

        /** Access-order LRU map of audio URI to the elapsedRealtime() of the failed lookup. */
        private val negativeArtworkCache = LinkedHashMap<String, Long>(64, 0.75f, true)

        /** Bounds how many fetches hold a materialised embedded picture at the same time. */
        private val fetchGate = Semaphore(MAX_CONCURRENT_FETCHES)

        /** Clears all recorded negative artwork misses so newly added covers are retried. */
        @Synchronized
        fun clearNegativeCache() {
            negativeArtworkCache.clear()
        }

        /** Returns true only while a recorded miss for [uriString] is still within its TTL. */
        @Synchronized
        private fun isNegativeCached(uriString: String): Boolean {
            val recordedAt = negativeArtworkCache[uriString] ?: return false
            if (SystemClock.elapsedRealtime() - recordedAt < NEGATIVE_CACHE_TTL_MS) return true
            negativeArtworkCache.remove(uriString)
            return false
        }

        /** Records [uriString] as missing artwork, evicting the least recently used entry. */
        @Synchronized
        private fun cacheNegativeArtwork(uriString: String) {
            if (uriString !in negativeArtworkCache &&
                negativeArtworkCache.size >= MAX_NEGATIVE_CACHE_ENTRIES
            ) {
                val eldest = negativeArtworkCache.keys.firstOrNull() ?: return
                negativeArtworkCache.remove(eldest)
            }
            negativeArtworkCache[uriString] = SystemClock.elapsedRealtime()
        }

        /** Drops [uriString] from the negative cache so real artwork is not shadowed by a miss. */
        @Synchronized
        private fun clearNegativeArtwork(uriString: String) {
            negativeArtworkCache.remove(uriString)
        }

        private fun readEmbeddedPicture(context: Context, uriString: String): ByteArray? {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(context, uriString.toUri())
                val bytes = retriever.embeddedPicture ?: return null
                if (bytes.isEmpty() || bytes.size > MAX_EMBEDDED_PICTURE_BYTES) null else bytes
            } finally {
                try {
                    retriever.release()
                } catch (_: Throwable) {
                }
            }
        }

        /**
         * Computes a downsampled target size respecting [scaleMode] without upscaling.
         * [Scale.FILL] targets covering both bounds while capping the longest edge to
         * [MAX_ARTWORK_SIZE]; [Scale.FIT] fits inside both bounds.
         */
        internal fun fitWithin(
            sourceWidth: Int,
            sourceHeight: Int,
            target: TargetSize,
            scaleMode: Scale = Scale.FIT
        ): Pair<Int, Int>? {
            if (sourceWidth <= 0 || sourceHeight <= 0) return null
            val maxWidth = target.width ?: MAX_ARTWORK_SIZE
            val maxHeight = target.height ?: MAX_ARTWORK_SIZE
            val widthRatio = maxWidth.toFloat() / sourceWidth
            val heightRatio = maxHeight.toFloat() / sourceHeight
            val rawScale = if (
                scaleMode == Scale.FILL &&
                target.width != null &&
                target.height != null
            ) {
                maxOf(widthRatio, heightRatio)
            } else {
                minOf(widthRatio, heightRatio)
            }
            val capScale = minOf(
                MAX_ARTWORK_SIZE.toFloat() / sourceWidth,
                MAX_ARTWORK_SIZE.toFloat() / sourceHeight
            )
            val scale = minOf(rawScale, capScale, 1f)
            if (scale >= 1f) return null
            val width = maxOf(1, (sourceWidth * scale).roundToInt())
            val height = maxOf(1, (sourceHeight * scale).roundToInt())
            return width to height
        }
    }
}
