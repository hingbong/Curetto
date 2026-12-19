package app.curetto.player.core.playback

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Asynchronous [BitmapLoader] for media notifications. It decodes embedded artwork from the
 * audio file first, falls back to decoding the URI as a plain image, and always returns a
 * bitmap whose longest edge is at most [MAX_ARTWORK_SIZE] pixels.
 *
 * Decoding executes on a dedicated background thread so Media3 notification updates never
 * block the main thread.
 */
@OptIn(UnstableApi::class)
internal class ArtworkBitmapLoader(context: Context) : BitmapLoader {
    private val appContext: Context = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver
    private val executor: ListeningExecutorService = MoreExecutors.listeningDecorator(
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "curetto-notification-artwork").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
    )

    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = executor.submit(
        Callable {
            decodeImage(ImageDecoder.createSource(ByteBuffer.wrap(data)))
        }
    )

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = executor.submit(
        Callable {
            decodeEmbeddedArtwork(uri)?.let { return@Callable it }
            val mimeType = resolver.getType(uri)
            if (mimeType != null && supportsMimeType(mimeType)) {
                decodeImage(ImageDecoder.createSource(resolver, uri))
            } else {
                throw IOException("No embedded artwork for non-image URI: $uri")
            }
        }
    )

    fun release() {
        executor.shutdownNow()
    }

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
            runCatching { retriever.release() }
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
        val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        if (scaled !== bitmap) {
            bitmap.recycle()
        }
        return scaled
    }

    companion object {
        const val MAX_ARTWORK_SIZE = 256
    }
}
