package app.curetto.player.feature.settings

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val BACKUP_TIMESTAMP_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)

/** Suggested SAF file name for a backup, e.g. `curetto-backup-20261216-114503.json`. */
fun backupFileName(
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault()
): String {
    val stamp = BACKUP_TIMESTAMP_FORMAT.format(Instant.ofEpochMilli(nowMs).atZone(zoneId))
    return "curetto-backup-$stamp.json"
}
