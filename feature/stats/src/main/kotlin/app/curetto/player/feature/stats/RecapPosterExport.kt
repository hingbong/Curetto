package app.curetto.player.feature.stats

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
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

private const val FILE_PROVIDER_AUTHORITY = "app.curetto.player.fileprovider"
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
            ?: throw IOException("无法在相册中创建图片文件")
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IOException("无法打开图片输出流")
            output.use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    throw IOException("PNG 编码失败")
                }
            }
            val completed = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, completed, null, null)
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            if (error is IOException) throw error
            throw IOException("保存海报失败", error)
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
        val directory = File(context.cacheDir, SHARED_POSTER_DIR)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("无法创建分享缓存目录")
        }
        val file = File(directory, "recap-${posterTimestamp()}.png")
        try {
            FileOutputStream(file).use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    throw IOException("PNG 编码失败")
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
        FileProvider.getUriForFile(context, FILE_PROVIDER_AUTHORITY, file)
    }
    withContext(Dispatchers.Main) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "分享 Recap").apply {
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
