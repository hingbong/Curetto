package app.curetto.player.core.designsystem.component.lyrics

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LyricsOffsetAdjusterTest {
    @Test
    fun rapidAdjusts_accumulateWithoutLostDeltasAndExecuteSerially() = runTest {
        var storedOffset = 0L
        var activeInFlight = 0
        var maxInFlight = 0
        val gate = CompletableDeferred<Unit>()
        val committed = mutableListOf<Long>()

        val adjuster = LyricsOffsetAdjuster(
            scope = this,
            adjustInRepository = { _, delta ->
                activeInFlight++
                if (activeInFlight > maxInFlight) maxInFlight = activeInFlight
                gate.await()
                storedOffset += delta
                activeInFlight--
                storedOffset
            },
            setInRepository = { _, value -> storedOffset = value },
            onCommitted = { committed.add(it) },
            onError = { error("Unexpected error: $it") }
        )

        adjuster.adjust(fileId = 1L, currentOffsetMs = 0L, deltaMs = 100L)
        adjuster.adjust(fileId = 1L, currentOffsetMs = 0L, deltaMs = 100L)
        adjuster.adjust(fileId = 1L, currentOffsetMs = 0L, deltaMs = 100L)

        assertEquals(1L to 300L, adjuster.optimisticOffset.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, maxInFlight)
        assertEquals(300L, storedOffset)
        assertEquals(1L to 300L, adjuster.optimisticOffset.value)
        assertEquals(listOf(1L, 1L, 1L), committed)
    }

    @Test
    fun adjustThenReset_executesInFifoOrderEndingAtZero() = runTest {
        var storedOffset = 0L
        val ops = mutableListOf<String>()
        val adjuster = LyricsOffsetAdjuster(
            scope = this,
            adjustInRepository = { _, delta ->
                ops.add("adjust:$delta")
                storedOffset += delta
                storedOffset
            },
            setInRepository = { _, value ->
                ops.add("set:$value")
                storedOffset = value
            },
            onError = { error("Unexpected error: $it") }
        )

        adjuster.adjust(fileId = 1L, currentOffsetMs = 0L, deltaMs = 500L)
        adjuster.reset(fileId = 1L)
        assertEquals(1L to 0L, adjuster.optimisticOffset.value)

        advanceUntilIdle()

        assertEquals(listOf("adjust:500", "set:0"), ops)
        assertEquals(0L, storedOffset)
        assertEquals(1L to 0L, adjuster.optimisticOffset.value)
    }

    @Test
    fun resetThenAdjust_executesInFifoOrderEndingAtHundred() = runTest {
        var storedOffset = 500L
        val ops = mutableListOf<String>()
        val adjuster = LyricsOffsetAdjuster(
            scope = this,
            adjustInRepository = { _, delta ->
                ops.add("adjust:$delta")
                storedOffset += delta
                storedOffset
            },
            setInRepository = { _, value ->
                ops.add("set:$value")
                storedOffset = value
            },
            onError = { error("Unexpected error: $it") }
        )

        adjuster.reset(fileId = 2L)
        adjuster.adjust(fileId = 2L, currentOffsetMs = 500L, deltaMs = 100L)
        assertEquals(2L to 100L, adjuster.optimisticOffset.value)

        advanceUntilIdle()

        assertEquals(listOf("set:0", "adjust:100"), ops)
        assertEquals(100L, storedOffset)
        assertEquals(2L to 100L, adjuster.optimisticOffset.value)
    }

    @Test
    fun adjust_clampsOptimisticOffsetToMaxBounds() = runTest {
        val adjuster = LyricsOffsetAdjuster(
            scope = this,
            adjustInRepository = { _, delta ->
                delta.coerceIn(-MAX_LYRICS_OFFSET_MS, MAX_LYRICS_OFFSET_MS)
            },
            setInRepository = { _, _ -> },
            onError = { error("Unexpected error: $it") }
        )

        adjuster.adjust(
            fileId = 1L,
            currentOffsetMs = MAX_LYRICS_OFFSET_MS - 100L,
            deltaMs = 500L
        )
        assertEquals(1L to MAX_LYRICS_OFFSET_MS, adjuster.optimisticOffset.value)
        advanceUntilIdle()

        adjuster.clear()
        adjuster.adjust(
            fileId = 1L,
            currentOffsetMs = -MAX_LYRICS_OFFSET_MS + 100L,
            deltaMs = -500L
        )
        assertEquals(1L to -MAX_LYRICS_OFFSET_MS, adjuster.optimisticOffset.value)
        advanceUntilIdle()
    }

    @Test
    fun error_clearsOptimisticOffsetAndInvokesOnError() = runTest {
        val boom = IllegalStateException("db failed")
        val errors = mutableListOf<Throwable>()
        val adjuster = LyricsOffsetAdjuster(
            scope = this,
            adjustInRepository = { _, _ -> throw boom },
            setInRepository = { _, _ -> },
            onError = { errors.add(it) }
        )

        adjuster.adjust(fileId = 1L, currentOffsetMs = 0L, deltaMs = 100L)
        assertEquals(1L to 100L, adjuster.optimisticOffset.value)

        advanceUntilIdle()

        assertNull(adjuster.optimisticOffset.value)
        assertEquals(listOf(boom), errors)
    }

    @Test
    fun onRepositorySynced_clearsOnlyWhenIdleAndMatchingValue() = runTest {
        val gate = CompletableDeferred<Unit>()
        val adjuster = LyricsOffsetAdjuster(
            scope = this,
            adjustInRepository = { _, delta ->
                gate.await()
                delta
            },
            setInRepository = { _, _ -> },
            onError = { error("Unexpected error: $it") }
        )

        adjuster.adjust(fileId = 1L, currentOffsetMs = 0L, deltaMs = 100L)
        adjuster.onRepositorySynced(fileId = 1L, syncedOffsetMs = 100L)
        assertEquals(1L to 100L, adjuster.optimisticOffset.value)

        gate.complete(Unit)
        advanceUntilIdle()

        adjuster.onRepositorySynced(fileId = 1L, syncedOffsetMs = 200L)
        assertEquals(1L to 100L, adjuster.optimisticOffset.value)

        adjuster.onRepositorySynced(fileId = 2L, syncedOffsetMs = 100L)
        assertEquals(1L to 100L, adjuster.optimisticOffset.value)

        adjuster.onRepositorySynced(fileId = 1L, syncedOffsetMs = 100L)
        assertNull(adjuster.optimisticOffset.value)
    }

    @Test
    fun runSerialized_waitsForPendingAdjustments() = runTest {
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        var serializedStarted = false
        val adjuster = LyricsOffsetAdjuster(
            scope = this,
            adjustInRepository = { _, delta ->
                events.add("adjust-start")
                gate.await()
                events.add("adjust-end")
                delta
            },
            setInRepository = { _, _ -> },
            onError = { error("Unexpected error: $it") }
        )

        adjuster.adjust(fileId = 1L, currentOffsetMs = 0L, deltaMs = 100L)
        val serializedJob = launch {
            adjuster.runSerialized {
                serializedStarted = true
                events.add("serialized")
            }
        }

        testScheduler.runCurrent()
        assertFalse(serializedStarted)
        assertEquals(listOf("adjust-start"), events)

        gate.complete(Unit)
        advanceUntilIdle()
        serializedJob.join()

        assertTrue(serializedStarted)
        assertEquals(listOf("adjust-start", "adjust-end", "serialized"), events)
    }
}
