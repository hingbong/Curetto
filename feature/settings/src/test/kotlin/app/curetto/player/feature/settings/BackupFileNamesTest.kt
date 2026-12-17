package app.curetto.player.feature.settings

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupFileNamesTest {
    private val utc = ZoneId.of("UTC")

    @Test
    fun formatsBackupNameFromInjectedTimestampAndZone() {
        val nowMs = Instant.parse("2026-12-16T11:45:03Z").toEpochMilli()

        assertEquals(
            "curetto-backup-20261216-114503.json",
            backupFileName(nowMs = nowMs, zoneId = utc)
        )
    }

    @Test
    fun formatsBackupNameUsingProvidedZone() {
        val nowMs = Instant.parse("2026-01-01T23:30:00Z").toEpochMilli()
        val shanghai = ZoneId.of("Asia/Shanghai")

        assertEquals(
            "curetto-backup-20260102-073000.json",
            backupFileName(nowMs = nowMs, zoneId = shanghai)
        )
    }
}
