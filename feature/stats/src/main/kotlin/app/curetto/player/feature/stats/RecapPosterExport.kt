package app.curetto.player.feature.stats

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SHARED_POSTER_DIR = "shared_posters"
private const val KEPT_SHARED_POSTER_FILES = 3

private val POSTER_TIMESTAMP_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)

/**
 * Compresses [bitmap] as a PNG into `Pictures/Curetto` through MediaStore. No storage permission
 * is required on API 29+. The entry is inserted as pending and only published after a successful
 * write. Throws [IOException] on failure.
 */
suspend fun saveRecapPosterToGallery(context: Context, bitmap: Bitmap) {
    withContext(Dispatchers.IO) {
        val localizedContext = ContextCompat.getContextForLanguage(context)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "curetto-recap-${posterTimestamp()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_PICTURES}/Curetto"
            )
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values)
            ?: throw IOException(
                localizedContext.getString(R.string.export_gallery_create_failed)
            )
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IOException(
                    localizedContext.getString(R.string.export_output_stream_failed)
                )
            output.use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    throw IOException(
                        localizedContext.getString(R.string.export_png_encode_failed)
                    )
                }
            }
            val completed = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, completed, null, null)
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            if (error is IOException) throw error
            throw IOException(
                localizedContext.getString(R.string.export_save_failed),
                error
            )
        }
    }
}

/**
 * Writes [bitmap] as a PNG below `cacheDir/shared_posters`, exposes it through the app's
 * FileProvider and launches a system share chooser. Throws [IOException] or
 * [IllegalArgumentException] on failure.
 */
suspend fun shareRecapPoster(context: Context, bitmap: Bitmap) {
    val contentUri = withContext(Dispatchers.IO) {
        val localizedContext = ContextCompat.getContextForLanguage(context)
        val directory = File(context.cacheDir, SHARED_POSTER_DIR)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException(
                localizedContext.getString(R.string.export_share_cache_failed)
            )
        }
        val file = File(directory, "recap-${posterTimestamp()}.png")
        try {
            FileOutputStream(file).use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    throw IOException(
                        localizedContext.getString(R.string.export_png_encode_failed)
                    )
                }
            }
        } catch (error: IOException) {
            file.delete()
            throw error
        }
        directory.listFiles()
            ?.sortedByDescending { cached -> cached.lastModified() }
            ?.drop(KEPT_SHARED_POSTER_FILES)
            ?.forEach { old -> runCatching { old.delete() } }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }
    withContext(Dispatchers.Main) {
        val localizedContext = ContextCompat.getContextForLanguage(context)
        val clipData = ClipData.newRawUri(
            localizedContext.getString(R.string.share_chooser_title),
            contentUri
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            this.clipData = clipData
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(
            sendIntent,
            localizedContext.getString(R.string.share_chooser_title)
        ).apply {
            this.clipData = clipData
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }
}

private fun posterTimestamp(): String {
    val now = Instant.now().atZone(ZoneId.systemDefault())
    return POSTER_TIMESTAMP_FORMAT.format(now)
}
