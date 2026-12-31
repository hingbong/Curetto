package app.curetto.player.core.designsystem.image

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ArtworkCandidatesTest {
    @Test
    fun skipsBrokenAndInaccessibleImagesInPriorityOrder() = runBlocking {
        val tried = mutableListOf<String>()
        val result = decodeCandidates(
            listOf(2 to "folder", 1 to "cover", 0 to "denied", 3 to "front")
        ) { uri ->
            tried.add(uri)
            when (uri) {
                "denied" -> throw IOException()
                "cover" -> null
                else -> uri
            }
        }
        assertEquals("folder", result)
        assertEquals(listOf("denied", "cover", "folder"), tried)
    }

    @Test
    fun cancellationStopsFallback() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                decodeCandidates<String>(listOf(0 to "cover", 1 to "folder")) {
                    throw CancellationException()
                }
            }
        }
    }
}
