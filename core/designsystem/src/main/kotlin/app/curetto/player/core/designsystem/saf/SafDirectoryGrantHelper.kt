package app.curetto.player.core.designsystem.saf

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import app.curetto.player.core.model.WhitelistPathPolicy

private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
private const val PRIMARY_VOLUME_PREFIX = "primary:"
private const val READ_WRITE_FLAGS =
    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

data class SafGrantOutcome(val readGranted: Boolean, val writeGranted: Boolean)

fun takePersistableReadWriteGrant(context: Context, uri: Uri): SafGrantOutcome {
    val resolver = context.contentResolver
    try {
        resolver.takePersistableUriPermission(uri, READ_WRITE_FLAGS)
        return SafGrantOutcome(readGranted = true, writeGranted = true)
    } catch (_: SecurityException) {
        // Fall back to read-only access when the document provider withholds write permission.
    }
    return try {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        SafGrantOutcome(readGranted = true, writeGranted = false)
    } catch (_: SecurityException) {
        SafGrantOutcome(readGranted = false, writeGranted = false)
    }
}

fun releasePersistableReadWriteGrants(context: Context, uriStrings: List<String>) {
    val resolver = context.contentResolver
    for (uriString in uriStrings) {
        val uri = runCatching { uriString.toUri() }.getOrNull() ?: continue
        val releasedCombined = runCatching {
            resolver.releasePersistableUriPermission(uri, READ_WRITE_FLAGS)
        }.isSuccess
        if (!releasedCombined) {
            runCatching {
                resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching {
                resolver.releasePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
    }
}

fun buildInitialDocumentTreeUri(relativePath: String?): Uri? {
    val normalized = WhitelistPathPolicy.normalize(relativePath ?: return null) ?: return null
    val documentId = "$PRIMARY_VOLUME_PREFIX${normalized.trimEnd('/')}"
    return DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, documentId)
}

fun relativePathFromExternalTreeUri(uri: Uri): String? {
    if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
    val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
    return WhitelistPathPolicy.relativePathFromTreeDocumentId(documentId)
}
