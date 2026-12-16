package app.curetto.player.core.scanner

/**
 * Normalization and matching for the user-configured folder whitelist and MediaStore
 * RELATIVE_PATH values. Paths are stored as `Dir/Sub/` with forward slashes and a trailing
 * slash, matching MediaStore's format; whitelist entries match exact folders and every
 * descendant (`Music/sync/` matches `Music/sync/` and `Music/sync/Album/`).
 */
object LibraryPathMatcher {
    private val MULTI_SLASH = Regex("/+")

    /**
     * Returns the normalized prefix (`Music/sync/`), an empty string for the root directory, or
     * null when [raw] is blank.
     */
    fun normalizeDirectoryPrefix(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val collapsed = collapse(trimmed)
        return if (collapsed.isEmpty()) "" else "$collapsed/"
    }

    fun normalizeRelativePath(raw: String): String {
        val collapsed = collapse(raw)
        return if (collapsed.isEmpty()) "" else "$collapsed/"
    }

    fun matches(relativePath: String, whitelistPaths: List<String>): Boolean {
        if (whitelistPaths.isEmpty()) return false
        val path = normalizeRelativePath(relativePath)
        return whitelistPaths.any { entry ->
            val prefix = normalizeDirectoryPrefix(entry) ?: return@any false
            prefix.isEmpty() || path.startsWith(prefix, ignoreCase = true)
        }
    }

    fun likePattern(prefix: String): String {
        val escaped = buildString {
            for (char in prefix) {
                when (char) {
                    '\\', '%', '_' -> {
                        append('\\')
                        append(char)
                    }
                    else -> append(char)
                }
            }
        }
        return "$escaped%"
    }

    private fun collapse(raw: String): String {
        val replaced = raw.trim().replace('\\', '/').removePrefix("primary:")
        return replaced.replace(MULTI_SLASH, "/").trim('/')
    }
}
