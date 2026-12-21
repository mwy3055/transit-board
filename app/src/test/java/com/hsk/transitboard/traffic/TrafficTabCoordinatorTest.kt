package com.hsk.transitboard.traffic

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TrafficTabCoordinatorTest {
    private val f = TrafficTestFixtures

    private class RecordingRepository(
        private val fetch: suspend (SavedJourney) -> JourneyTrafficReport,
    ) : JourneyTrafficRepository {
        val requested = mutableListOf<String>()
        override suspend fun query(journey: SavedJourney): JourneyTrafficReport {
            requested += journey.requestKey()
            return fetch(journey)
        }
    }

    @Test fun entryQueriesOnceAndTimeAloneNeverTriggersAnotherQuery() = runTest {
        val repository = RecordingRepository { f.report(it) }
        val coordinator = TrafficTabCoordinator(backgroundScope, repository) { f.now }
        coordinator.onTabOpened(f.journey())
        runCurrent()
        coordinator.onTabOpened(f.journey())
        advanceTimeBy(86_400_000)
        runCurrent()
        assertEquals(1, repository.requested.size)
        coordinator.onTabClosed()
        coordinator.onTabOpened(f.journey())
        runCurrent()
        assertEquals(2, repository.requested.size)
        coordinator.onTabClosed()
    }

    @Test fun hiddenSelectionAndHiddenRefreshDoNotQuery() = runTest {
        val repository = RecordingRepository { f.report(it) }
        val coordinator = TrafficTabCoordinator(backgroundScope, repository)
        coordinator.onJourneySelected(f.journey())
        coordinator.refresh()
        runCurrent()
        assertTrue(repository.requested.isEmpty())
    }

    @Test fun duplicateRefreshDuringARequestIsCoalesced() = runTest {
        val repository = RecordingRepository { delay(1000); f.report(it) }
        val coordinator = TrafficTabCoordinator(backgroundScope, repository)
        coordinator.onTabOpened(f.journey())
        runCurrent()
        coordinator.refresh()
        coordinator.refresh()
        runCurrent()
        assertEquals(1, repository.requested.size)
        advanceTimeBy(1001)
        runCurrent()
        coordinator.refresh()
        runCurrent()
        assertEquals(2, repository.requested.size)
        coordinator.onTabClosed()
    }

    @Test fun lateResponseForOldJourneyCannotReplaceTheCurrentJourney() = runTest {
        val old = f.journey("old")
        val current = f.journey("current")
        val repository = RecordingRepository {
            if (it.id == "old") withContext(NonCancellable) { delay(500) }
            f.report(it)
        }
        val coordinator = TrafficTabCoordinator(backgroundScope, repository)
        coordinator.onTabOpened(old)
        runCurrent()
        coordinator.onJourneySelected(current)
        runCurrent()
        assertEquals(current.requestKey(), coordinator.state.value.report?.requestKey)
        advanceTimeBy(501)
        runCurrent()
        assertEquals(current.requestKey(), coordinator.state.value.report?.requestKey)
        coordinator.onTabClosed()
    }

    @Test fun failedRefreshKeepsOriginalSnapshotAndOriginalSuccessfulTimestamp() = runTest {
        var fail = false
        val repository = RecordingRepository {
            if (fail) f.report(it, f.now + 2000, TrafficFetchOutcome.FAILED) else f.report(it, f.now)
        }
        var clock = f.now
        val coordinator = TrafficTabCoordinator(backgroundScope, repository) { clock }
        coordinator.onTabOpened(f.journey())
        runCurrent()
        fail = true
        clock += 2000
        coordinator.refresh()
        runCurrent()
        assertEquals(f.now, coordinator.state.value.report?.queriedAtMillis)
        assertEquals(clock, coordinator.state.value.lastAttemptAtMillis)
        assertNotNull(coordinator.state.value.error)
        coordinator.onTabClosed()
    }

    @Test fun editedJourneyDoesNotReuseAResultFromItsPreviousRevision() = runTest {
        var slow = false
        val repository = RecordingRepository {
            if (slow) delay(500)
            f.report(it)
        }
        val coordinator = TrafficTabCoordinator(backgroundScope, repository)
        coordinator.onTabOpened(f.journey())
        runCurrent()
        slow = true
        coordinator.onJourneySelected(f.journey(revision = 2))
        assertNull(coordinator.state.value.report)
        runCurrent()
        advanceTimeBy(501)
        runCurrent()
        assertEquals(f.journey(revision = 2).requestKey(), coordinator.state.value.report?.requestKey)
        assertEquals(2, repository.requested.size)
        coordinator.onTabClosed()
    }

    @Test fun closingTheTabInvalidatesEvenANonCancellableLateResponse() = runTest {
        val repository = RecordingRepository {
            withContext(NonCancellable) { delay(500) }
            f.report(it)
        }
        val coordinator = TrafficTabCoordinator(backgroundScope, repository)
        coordinator.onTabOpened(f.journey())
        runCurrent()
        coordinator.onTabClosed()
        advanceTimeBy(501)
        runCurrent()
        assertNull(coordinator.state.value.report)
        assertFalse(coordinator.state.value.loading)
    }
}
