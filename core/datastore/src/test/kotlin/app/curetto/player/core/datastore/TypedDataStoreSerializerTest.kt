package app.curetto.player.core.datastore

import androidx.datastore.core.CorruptionException
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AppThemeMode
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSortField
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class TypedDataStoreSerializerTest {
    @Test
    fun distinguishesEmptyFoldersFromInvalidPreferences() = runTest {
        suspend fun folders(json: String) =
            UserPreferencesDataSerializer.readFrom(json.byteInputStream()).scanFolders()

        assertEquals(listOf("Music/sync/"), folders("{}"))
        assertEquals(emptyList<String>(), folders("""{"whitelistPaths":[]}"""))
        assertNull(folders("""{"whitelistPaths":["Music/","../"]}"""))
        assertNull(folders("""{"whitelistPaths":[""]}"""))
        assertNull(folders("""{"whitelistPaths":[],"repairedFromCorruption":true}"""))
    }

    @Test
    fun userPreferencesRoundTripsAllFields() = runTest {
        val original = UserPreferencesData(
            whitelistPaths = listOf("Music/sync/", "Music/lossless/"),
            audioOffloading = false,
            artworkColorMode = ArtworkColorMode.SYSTEM_DYNAMIC,
            themeMode = AppThemeMode.DARK,
            gridDensity = GridDensity.COMPACT,
            trackSortField = TrackSortField.DATE_ADDED,
            trackSortDirection = SortDirection.ASCENDING.name,
            albumSortField = AlbumSortField.YEAR,
            albumSortDirection = SortDirection.ASCENDING.name,
            artistSortField = ArtistSortField.ALBUM_COUNT,
            artistSortDirection = SortDirection.ASCENDING.name,
            playlistSortField = PlaylistSortField.UPDATED_AT,
            playlistSortDirection = SortDirection.ASCENDING.name,
            repairedFromCorruption = true
        )
        val output = ByteArrayOutputStream()
        UserPreferencesDataSerializer.writeTo(original, output)
        val decoded = UserPreferencesDataSerializer.readFrom(
            ByteArrayInputStream(output.toByteArray())
        )
        assertEquals(original, decoded)
    }

    @Test
    fun userPreferencesIgnoresUnknownKeysAndFallsBackUnknownEnums() = runTest {
        val json = """
            {
              "whitelistPaths": ["Music/custom/"],
              "audioOffloading": false,
              "artworkColorMode": "FUTURE_COLOR",
              "themeMode": "FUTURE_THEME",
              "gridDensity": "FUTURE_DENSITY",
              "pinyinFallbackForHan": true,
              "trackSortField": "FUTURE_TRACK_SORT",
              "trackSortDirection": "FUTURE_DIR",
              "albumSortField": "YEAR",
              "albumSortDirection": "FUTURE_DIR",
              "artistSortField": "FUTURE_ARTIST_SORT",
              "artistSortDirection": null,
              "playlistSortField": "UPDATED_AT",
              "playlistSortDirection": "UNKNOWN",
              "unexpectedFutureKey": 123
            }
        """.trimIndent()

        val decoded = UserPreferencesDataSerializer.readFrom(
            ByteArrayInputStream(json.toByteArray(Charsets.UTF_8))
        )
        val domain = decoded.toUserPreferences()

        assertEquals(listOf("Music/custom/"), domain.whitelistPaths)
        assertFalse(domain.audioOffloading)
        assertEquals(ArtworkColorMode.VIBRANT_FIRST, domain.artworkColorMode)
        assertEquals(AppThemeMode.SYSTEM, domain.themeMode)
        assertEquals(GridDensity.STANDARD, domain.gridDensity)
        assertEquals(TrackSortField.TITLE, domain.trackSortField)
        assertEquals(SortDirection.ASCENDING, domain.trackSortDirection)
        assertEquals(AlbumSortField.YEAR, domain.albumSortField)
        assertEquals(SortDirection.DESCENDING, domain.albumSortDirection)
        assertEquals(ArtistSortField.NAME, domain.artistSortField)
        assertEquals(SortDirection.ASCENDING, domain.artistSortDirection)
        assertEquals(PlaylistSortField.UPDATED_AT, domain.playlistSortField)
        assertEquals(SortDirection.DESCENDING, domain.playlistSortDirection)
        assertFalse(decoded.repairedFromCorruption)
    }

    @Test
    fun userPreferencesThrowsCorruptionExceptionOnInvalidOrEmptyJson() = runTest {
        for (payload in listOf("", "   ", "{not-json")) {
            try {
                UserPreferencesDataSerializer.readFrom(
                    ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8))
                )
                fail("Expected CorruptionException for payload: '$payload'")
            } catch (_: CorruptionException) {
                // Expected.
            }
        }
    }

    @Test
    fun localDeviceStateRoundTripsWithUnicodeSafUrisAndSavedQueue() = runTest {
        val original = LocalDeviceStateData(
            deviceInstanceId = "device-uuid-1234",
            repairedFromCorruption = true,
            lastScanMs = 1_700_000_000_000L,
            savedQueue = SavedPlaybackQueueData(
                fileIds = listOf(10L, 20L, 30L),
                currentFileId = 20L,
                playOrderMode = "SHUFFLE",
                repeatMode = "ALL",
                currentIndex = 1,
                originalFileIds = listOf(30L, 10L, 20L)
            ),
            safTreeUris = mapOf(
                "Music/sync/" to "content://com.android.externalstorage/tree/primary%3AMusic",
                "Music/日本語=テスト/" to "content://provider/tree/abc:def\nline"
            )
        )
        val output = ByteArrayOutputStream()
        LocalDeviceStateDataSerializer.writeTo(original, output)
        val decoded = LocalDeviceStateDataSerializer.readFrom(
            ByteArrayInputStream(output.toByteArray())
        )
        assertEquals(original, decoded)
    }

    @Test
    fun localDeviceStateIgnoresUnknownKeys() = runTest {
        val json = """
            {
              "deviceInstanceId": "dev-42",
              "lastScanMs": 99,
              "futureField": "ignored"
            }
        """.trimIndent()
        val decoded = LocalDeviceStateDataSerializer.readFrom(
            ByteArrayInputStream(json.toByteArray(Charsets.UTF_8))
        )
        assertEquals("dev-42", decoded.deviceInstanceId)
        assertEquals(99L, decoded.lastScanMs)
        assertFalse(decoded.repairedFromCorruption)
        assertNull(decoded.savedQueue)
        assertEquals(emptyMap<String, String>(), decoded.safTreeUris)
    }

    @Test
    fun localDeviceStateThrowsCorruptionExceptionOnInvalidOrEmptyJson() = runTest {
        for (payload in listOf("", "[]", "{broken")) {
            try {
                LocalDeviceStateDataSerializer.readFrom(
                    ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8))
                )
                fail("Expected CorruptionException for payload: '$payload'")
            } catch (_: CorruptionException) {
                // Expected.
            }
        }
    }

    @Test
    fun savedPlaybackQueueDefaultsCurrentIndexAndOriginalFileIds() {
        val dataQueue = SavedPlaybackQueueData(fileIds = listOf(1L, 2L))
        assertEquals(-1, dataQueue.currentIndex)
        assertNull(dataQueue.currentFileId)
        assertEquals(emptyList<Long>(), dataQueue.originalFileIds)

        val queue = SavedPlaybackQueue(
            fileIds = listOf(1L, 2L),
            currentFileId = 2L,
            playOrderMode = "SEQUENTIAL",
            repeatMode = "OFF"
        )
        assertEquals(-1, queue.currentIndex)
        assertEquals(emptyList<Long>(), queue.originalFileIds)
    }

    @Test
    fun localDeviceStateLegacySavedQueueDefaultsOriginalFileIdsToEmpty() = runTest {
        val json = """
            {
              "savedQueue": {
                "fileIds": [10, 20],
                "currentFileId": 20,
                "playOrderMode": "SHUFFLE",
                "repeatMode": "ALL",
                "currentIndex": 1
              }
            }
        """.trimIndent()
        val decoded = LocalDeviceStateDataSerializer.readFrom(
            ByteArrayInputStream(json.toByteArray(Charsets.UTF_8))
        )
        assertEquals(emptyList<Long>(), decoded.savedQueue?.originalFileIds)
    }
}
