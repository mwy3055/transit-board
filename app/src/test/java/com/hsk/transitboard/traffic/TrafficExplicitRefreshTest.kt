package com.hsk.transitboard.traffic

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TrafficExplicitRefreshTest {
    @Test fun entryAndSelectionAllowReuseButRefreshRequestsFreshData() = runTest {
        val f = TrafficTestFixtures
        val calls = mutableListOf<String>()
        val repo = object : JourneyTrafficRepository, ExplicitJourneyTrafficRefresh {
            override suspend fun query(journey: SavedJourney): JourneyTrafficReport {
                calls += "auto"; return f.report(journey)
            }
            override suspend fun queryFresh(journey: SavedJourney): JourneyTrafficReport {
                calls += "fresh"; return f.report(journey)
            }
        }
        val coordinator = TrafficTabCoordinator(backgroundScope, repo) { f.now }
        coordinator.onTabOpened(f.journey())
        runCurrent()
        coordinator.refresh()
        runCurrent()
        coordinator.onJourneySelected(f.journey("another"))
        runCurrent()
        coordinator.onTabClosed()
        coordinator.onTabOpened(f.journey("another"))
        runCurrent()
        coordinator.onTabClosed()
        assertEquals(listOf("auto", "fresh", "auto", "auto"), calls)
    }
}
