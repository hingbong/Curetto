package app.curetto.player.core.designsystem.saf

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val EXPORT_DRAFT_DIR = "lyrics_export_drafts"
private const val EXPORT_DRAFT_MAX_AGE_MS = 24L * 60L * 60L * 1000L

suspend fun stageLyricsExportDraft(context: Context, content: String): String? =
    withContext(Dispatchers.IO) {
        try {
            val dir = File(context.cacheDir, EXPORT_DRAFT_DIR)
            if (!dir.isDirectory && !dir.mkdirs()) {
                return@withContext null
            }
            val cutoffMs = System.currentTimeMillis() - EXPORT_DRAFT_MAX_AGE_MS
            dir.listFiles()?.forEach { child ->
                if (child.isFile && child.lastModified() < cutoffMs) {
                    child.delete()
                }
            }
            val fileName = "${UUID.randomUUID()}.tmp"
            val draftFile = File(dir, fileName)
            try {
                draftFile.writeText(content, Charsets.UTF_8)
                fileName
            } catch (e: CancellationException) {
                draftFile.delete()
                throw e
            } catch (_: Exception) {
                draftFile.delete()
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

suspend fun consumeLyricsExportDraft(context: Context, draftFileName: String?): String? =
    withContext(Dispatchers.IO) {
        val file = resolveDraftFile(context, draftFileName) ?: return@withContext null
        try {
            if (file.isFile) file.readText(Charsets.UTF_8) else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            runCatching { file.delete() }
        }
    }

suspend fun deleteLyricsExportDraft(context: Context, draftFileName: String?) =
    withContext(Dispatchers.IO) {
        val file = resolveDraftFile(context, draftFileName) ?: return@withContext
        try {
            file.delete()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort draft cleanup.
        }
    }

suspend fun bestEffortDeleteExportDocument(context: Context, uri: Uri) =
    withContext(Dispatchers.IO) {
        try {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort cleanup for partially written export documents.
        }
    }

private fun resolveDraftFile(context: Context, draftFileName: String?): File? {
    if (draftFileName.isNullOrBlank()) return null
    val safeName = File(draftFileName).name
    if (safeName.isBlank() || safeName == "." || safeName == "..") return null
    return File(File(context.cacheDir, EXPORT_DRAFT_DIR), safeName)
}
