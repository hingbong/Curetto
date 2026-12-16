package app.curetto.player.core.model

data class ImportResult(
    val insertedPlayEvents: Int,
    val skippedDuplicateEvents: Int,
    val mergedPlaylists: Int,
    val importedRules: Int,
    val relinkedTracksCount: Int
)

data class ScanProgress(
    val isScanning: Boolean = false,
    val scannedCount: Int = 0,
    val totalFound: Int = 0,
    val lastScanError: String? = null
)
