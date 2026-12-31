package app.curetto.player.feature.library

internal enum class LibrarySetupStep {
    FOLDERS,
    REQUEST,
    RECOVER,
    SCAN
}

internal fun librarySetupStep(
    hasFolders: Boolean,
    hasPermission: Boolean,
    denied: Boolean
): LibrarySetupStep = when {
    !hasFolders -> LibrarySetupStep.FOLDERS
    hasPermission -> LibrarySetupStep.SCAN
    denied -> LibrarySetupStep.RECOVER
    else -> LibrarySetupStep.REQUEST
}
