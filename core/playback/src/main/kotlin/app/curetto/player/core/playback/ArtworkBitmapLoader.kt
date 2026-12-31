package app.curetto.player.core.playback

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import app.curetto.player.core.model.SiblingArtworkResolver
import com.google.common.util.concurrent.ListenableFuture
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.guava.asListenableFuture
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Asynchronous [BitmapLoader] for media notifications. It decodes embedded artwork from the
 * audio file first, falls back to decoding the URI as a plain image, and always returns a
 * bitmap whose longest edge is at most [MAX_ARTWORK_SIZE] pixels.
 *
 * Decoding executes serially on a single-parallelism background coroutine dispatcher so Media3
 * notification updates never block the main thread. Each returned future cancels only its own job,
 * and a small LRU cache speeds up repeated lookups.
 */
@OptIn(UnstableApi::class)
internal class ArtworkBitmapLoader(
    context: Context,
    private val siblingArtworkResolver: SiblingArtworkResolver? = null
) : BitmapLoader {
    private val appContext: Context = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val released = AtomicBoolean(false)
    private val bitmapCache = LruCache<String, Bitmap>(MAX_CACHE_ENTRIES)

    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = submitRequest(
        cacheKey = null
    ) {
        decodeImage(ImageDecoder.createSource(ByteBuffer.wrap(data)))
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = submitRequest(
        cacheKey = uri.toString()
    ) {
        decodeEmbeddedArtwork(uri)?.let { return@submitRequest it }
        val sibling = try {
            siblingArtworkResolver?.decodeSiblingArtwork(uri.toString()) { candidate ->
                decodeImage(ImageDecoder.createSource(resolver, candidate.toUri()))
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
        if (sibling != null) return@submitRequest sibling
        val mimeType = resolver.getType(uri)
        if (mimeType != null && supportsMimeType(mimeType)) {
            decodeImage(ImageDecoder.createSource(resolver, uri))
        } else {
            throw IOException("No embedded artwork for non-image URI: $uri")
        }
    }

    fun release() {
        released.set(true)
        scope.cancel()
        synchronized(bitmapCache) {
            bitmapCache.evictAll()
        }
    }

    private fun submitRequest(
        cacheKey: String?,
        loader: suspend () -> Bitmap
    ): ListenableFuture<Bitmap> {
        if (cacheKey != null) {
            val cached = synchronized(bitmapCache) { bitmapCache.get(cacheKey) }
            if (cached != null && !cached.isRecycled) {
                return CompletableDeferred(cached).asListenableFuture()
            }
        }
        if (released.get() || !scope.isActive) {
            return cancelledFuture()
        }
        val result = CompletableDeferred<Bitmap>()
        val job = scope.launch {
            try {
                ensureActive()
                if (cacheKey != null) {
                    val cached = synchronized(bitmapCache) { bitmapCache.get(cacheKey) }
                    if (cached != null && !cached.isRecycled) {
                        result.complete(cached)
                        return@launch
                    }
                }
                val bitmap = loader()
                ensureActive()
                if (cacheKey != null && !bitmap.isRecycled) {
                    synchronized(bitmapCache) {
                        if (!released.get()) {
                            bitmapCache.put(cacheKey, bitmap)
                        }
                    }
                }
                result.complete(bitmap)
            } catch (cancellation: CancellationException) {
                result.cancel(cancellation)
                throw cancellation
            } catch (error: Throwable) {
                result.completeExceptionally(error)
            }
        }
        result.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                job.cancel(cause)
            }
        }
        job.invokeOnCompletion { cause ->
            if (cause is CancellationException && result.isActive) {
                result.cancel(cause)
            }
        }
        if (released.get()) {
            job.cancel()
            result.cancel()
        }
        return result.asListenableFuture()
    }

    private fun cancelledFuture(): ListenableFuture<Bitmap> =
        CompletableDeferred<Bitmap>().apply { cancel() }.asListenableFuture()

    private fun decodeEmbeddedArtwork(uri: Uri): Bitmap? {
        val scheme = uri.scheme
        if (scheme != ContentResolver.SCHEME_CONTENT && scheme != ContentResolver.SCHEME_FILE) {
            return null
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(appContext, uri)
            retriever.embeddedPicture?.let { picture ->
                decodeImage(ImageDecoder.createSource(ByteBuffer.wrap(picture)))
            }
        } catch (error: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
    }

    private fun decodeImage(source: ImageDecoder.Source): Bitmap {
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val width = info.size.width
            val height = info.size.height
            val longestEdge = maxOf(width, height)
            if (longestEdge > MAX_ARTWORK_SIZE) {
                val scale = MAX_ARTWORK_SIZE.toFloat() / longestEdge
                val targetWidth = (width * scale).roundToInt().coerceIn(1, MAX_ARTWORK_SIZE)
                val targetHeight = (height * scale).roundToInt().coerceIn(1, MAX_ARTWORK_SIZE)
                decoder.setTargetSize(targetWidth, targetHeight)
            }
        }
        return scaleDownIfNeeded(decoded)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap): Bitmap {
        val longestEdge = maxOf(bitmap.width, bitmap.height)
        if (longestEdge <= MAX_ARTWORK_SIZE) return bitmap
        val scale = MAX_ARTWORK_SIZE.toFloat() / longestEdge
        val targetWidth = (bitmap.width * scale).roundToInt().coerceIn(1, MAX_ARTWORK_SIZE)
        val targetHeight = (bitmap.height * scale).roundToInt().coerceIn(1, MAX_ARTWORK_SIZE)
        val scaled = bitmap.scale(targetWidth, targetHeight)
        if (scaled !== bitmap) {
            bitmap.recycle()
        }
        return scaled
    }

    companion object {
        const val MAX_ARTWORK_SIZE = 256
        private const val MAX_CACHE_ENTRIES = 12
    }
}
