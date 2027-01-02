package app.curetto.player.core.datastore

import androidx.datastore.core.DataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class LocalDeviceStateStoreImplTest {
    @Test
    fun getSafTreeUrisReturnsStoredMapping() = runTest {
        val expected = mapOf(
            "Music/" to "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        )
        val store = LocalDeviceStateStoreImpl(
            FakeLocalDeviceStateDataStore(
                MutableStateFlow(LocalDeviceStateData(safTreeUris = expected))
            )
        )

        assertEquals(expected, store.getSafTreeUris())
    }

    @Test
    fun getSafTreeUrisRethrowsIoExceptionInsteadOfReturningEmptyMap() = runTest {
        val expected = IOException("transient read failure")
        val store = LocalDeviceStateStoreImpl(
            FakeLocalDeviceStateDataStore(flow { throw expected })
        )

        try {
            val unused = store.getSafTreeUris()
            fail("Expected IOException but got $unused")
        } catch (thrown: IOException) {
            assertSame(expected, thrown)
        }
    }

    @Test
    fun pruneSafTreeUrisKeepsSubdirectoryUnderAllowedRootAndDropsUnrelatedOrSibling() = runTest {
        val musicSubUri =
            "content://com.android.externalstorage.documents/tree/primary%3AMusic%2FSub"
        val music2Uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic2"
        val downloadsUri =
            "content://com.android.externalstorage.documents/tree/primary%3ADownloads"
        val state = MutableStateFlow(
            LocalDeviceStateData(
                safTreeUris = mapOf(
                    "Music/Sub/" to musicSubUri,
                    "Music2/" to music2Uri,
                    "Downloads/" to downloadsUri
                )
            )
        )
        val store = LocalDeviceStateStoreImpl(FakeLocalDeviceStateDataStore(state))

        store.pruneSafTreeUris(setOf("Music/"))

        assertEquals(mapOf("Music/Sub/" to musicSubUri), store.getSafTreeUris())
    }

    @Test
    fun pruneSafTreeUrisRemovesSubdirectoryWhenRootIsRemoved() = runTest {
        val musicSubUri =
            "content://com.android.externalstorage.documents/tree/primary%3AMusic%2FSub"
        val state = MutableStateFlow(
            LocalDeviceStateData(
                safTreeUris = mapOf("Music/Sub/" to musicSubUri)
            )
        )
        val store = LocalDeviceStateStoreImpl(FakeLocalDeviceStateDataStore(state))

        store.pruneSafTreeUris(emptySet())

        assertEquals(emptyMap<String, String>(), store.getSafTreeUris())
    }

    private class FakeLocalDeviceStateDataStore(
        override val data: Flow<LocalDeviceStateData>,
        private val state: MutableStateFlow<LocalDeviceStateData>? = null
    ) : DataStore<LocalDeviceStateData> {
        constructor(state: MutableStateFlow<LocalDeviceStateData>) : this(
            data = state,
            state = state
        )

        override suspend fun updateData(
            transform: suspend (t: LocalDeviceStateData) -> LocalDeviceStateData
        ): LocalDeviceStateData {
            val backingState = state ?: throw UnsupportedOperationException("Not used in test")
            val updated = transform(backingState.value)
            backingState.value = updated
            return updated
        }
    }
}
