package app.curetto.player.feature.settings

/** Default whitelist directory, matching the scanner's MediaStore RELATIVE_PATH convention. */
internal const val DEFAULT_WHITELIST_PATH = "Music/sync/"

/**
 * Normalizes a directory path to the `"Dir/Sub/"` form used by the scanner. Blank paths,
 * root-only paths and paths containing `.` / `..` segments are rejected.
 */
internal fun normalizeWhitelistPath(raw: String): String? {
    val trimmed = raw.trim().replace('\\', '/').trim('/')
    if (trimmed.isEmpty()) return null
    val segments = trimmed.split('/')
    if (segments.any { segment -> segment.isEmpty() || segment == "." || segment == ".." }) {
        return null
    }
    return "$trimmed/"
}

/**
 * Converts a SAF tree document ID to a scanner relative path. External storage document IDs look
 * like `"primary:Music/sync"` or `"1234-5678:Music/sync"`; the part after the first `:` is used so
 * both primary and removable volumes resolve to the same MediaStore RELATIVE_PATH prefix.
 */
internal fun relativePathFromTreeDocumentId(documentId: String?): String? {
    if (documentId.isNullOrBlank()) return null
    val separator = documentId.indexOf(':')
    if (separator < 0) return null
    return normalizeWhitelistPath(documentId.substring(separator + 1))
}

/** Appends [addedPath] to [current] after normalization, ignoring duplicates. */
internal fun appendWhitelistPath(current: List<String>, addedPath: String): List<String> {
    val normalized = normalizeWhitelistPath(addedPath) ?: return current
    if (current.any { existing -> normalizeWhitelistPath(existing) == normalized }) {
        return current
    }
    return current + normalized
}
