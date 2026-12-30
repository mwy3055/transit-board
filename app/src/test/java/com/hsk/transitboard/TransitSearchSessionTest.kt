package com.hsk.transitboard

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.ui.unit.dp
import com.hsk.transitboard.data.bus.FakeTransitSearchRepository
import com.hsk.transitboard.data.bus.RouteBusPosition
import com.hsk.transitboard.data.bus.RouteMarker
import com.hsk.transitboard.data.bus.RoutePoint
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitSearchRepository
import com.hsk.transitboard.data.bus.TransitSearchResults
import com.hsk.transitboard.data.bus.routeMarkers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TransitSearchSessionTest {
    private val sample = FakeTransitSearchRepository()

    @Test
    fun `normalizes route suffixes without changing stop numbers or names`() {
        assertEquals("104", normalizeSearchInput(" 104번 버스 "))
        assertEquals("N62", normalizeSearchInput("N62번"))
        assertEquals("강북04", normalizeSearchInput("강북04 버스"))
        assertEquals("09168", normalizeSearchInput("09168"))
        assertEquals("서울역 1번 출구", normalizeSearchInput("서울역 1번 출구"))
    }

    @Test
    fun `a late result cannot replace new input and returning does not search again`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val session = SearchSession()
        var calls = 0
        val repo = object : TransitSearchRepository by sample {
            override suspend fun search(input: String): TransitSearchResults {
                calls++
                if (input == "104") delay(1_000)
                return sample.search(input)
            }
        }
        session.edit("104번")
        val first = launch { session.search(repo, dispatcher) }
        advanceTimeBy(299)
        assertEquals(0, calls)
        advanceTimeBy(10)
        session.edit("09168")
        session.search(repo, dispatcher)
        first.join()
        session.search(repo, dispatcher)
        assertEquals(2, calls)
        assertEquals("09168", session.results!!.stops.single().stop.displayId)
        session.edit("")
        assertNull(session.results)
        assertFalse(session.failed)
    }

    @Test
    fun `failed search may be retried without editing and only selected queries are recent`() = runTest {
        val session = SearchSession()
        val dispatcher = StandardTestDispatcher(testScheduler)
        session.edit("104")
        session.search(object : TransitSearchRepository by sample {
            override suspend fun search(input: String): TransitSearchResults = error("Offline")
        }, dispatcher)
        assertTrue(session.failed)
        assertTrue(session.recent.isEmpty())
        session.search(sample, dispatcher)
        assertFalse(session.failed)
        assertEquals("104", session.results!!.routes.single().route.routeNumber.value)
        listOf("104","109","110","111","112","113"," 109 ").forEach {
            session.edit(it)
            session.recordQuery()
        }
        assertEquals(listOf("109","113","112","111","110"), session.recent)
    }

    @Test
    fun `find returns original indexes including both directions and preserves save coordinates`() = runTest {
        val route = sample.search("104").routes.single()
        val stops = sample.getStopsForRoute(route)
        val loop = stops + stops.first()
        assertEquals(listOf(0, 4), loop.findStops(" 09166 "))
        assertEquals(listOf(0, 2, 3, 4), loop.findStops("삼양"))
        assertTrue(loop.findStops(" ").isEmpty())
        val pair = stops.first().pairWith(route)
        assertEquals(stops.first().stopLocation, pair.stopLocation)
        assertEquals(route.route, pair.route)
    }

    @Test
    fun `moving bus follows the two actual stop centers while scrolling past a wrapped row`() {
        fun row(number: Int, top: Int, height: Int) = object : LazyListItemInfo {
            override val index = number
            override val key = number
            override val offset = top
            override val size = height
        }
        val heights = intArrayOf(80, 120)
        val visible = listOf(row(0, -20, 80), row(1, 60, 120))
        assertEquals(20f, RoutePoint(0).centerY(visible, heights))
        assertEquals(45f, RoutePoint(0, .25).centerY(visible, heights))
        assertEquals(95f, RoutePoint(0, .75).centerY(visible, heights))
        assertEquals(120f, RoutePoint(1).centerY(visible, heights))
        assertEquals(45f, RoutePoint(0, .25).centerY(visible.take(1), heights))
        assertEquals(25f, RoutePoint(0, .75).centerY(listOf(row(1, -10, 120)), heights))
        assertEquals(30f, RoutePoint(0, .75).centerY(listOf(row(1, 0, 120)), IntArray(2)))
        assertNull(RoutePoint(0, .25).centerY(emptyList(), heights))
    }

    @Test
    fun `a shared position adds just the number to the bus icon at stops and between them`() = runTest {
        val route = sample.search("104").routes.single()
        val stops = sample.getStopsForRoute(route).mapIndexed { i, stop -> stop.copy(routeOrder = i + 1) }
        val markers = stops.routeMarkers(listOf(
            RouteBusPosition(2, "a", atStop = true),
            RouteBusPosition(2, "b", atStop = true),
            RouteBusPosition(2, "c", sectionProgress = .75),
            RouteBusPosition(2, "d", sectionProgress = .75),
            RouteBusPosition(3, "e", sectionProgress = .25),
            RouteBusPosition(4, "f", atStop = true),
        ))
        assertEquals(mapOf(
            RoutePoint(0, .75) to "2",
            RoutePoint(1) to "2",
            RoutePoint(1, .25) to null,
            RoutePoint(3) to null,
        ), markers.mapValues { (_, marker) -> BusBadgeLayout(marker.count).countText })
    }

    @Test
    fun `single and grouped badges align on the left of the line and clear the largest stop dot`() {
        val single = BusBadgeLayout(1)
        val group = BusBadgeLayout(12)
        assertEquals("12", group.countText)
        assertTrue(group.width > single.width)
        assertEquals(single.left + single.width, group.left + group.width)
        for (badge in listOf(single, group)) {
            assertTrue(badge.left >= 0.dp)
            assertTrue(badge.left + badge.width <= routeLineX - 9.dp)
        }
        assertTrue(group.zIndex > single.zIndex)
    }

    @Test
    fun `close buses keep separate positions in one column even across a shared stop`() = runTest {
        val route = sample.search("104").routes.single()
        val stops = sample.getStopsForRoute(route).mapIndexed { i, stop -> stop.copy(routeOrder = i + 1) }
        val markers = stops.routeMarkers(listOf(
            RouteBusPosition(2, "a", sectionProgress = .92),
            RouteBusPosition(2, "b", atStop = true),
            RouteBusPosition(2, "c", atStop = true),
            RouteBusPosition(3, "d", sectionProgress = .08),
            RouteBusPosition(3, "e", sectionProgress = .081),
        ))
        assertEquals(listOf(RoutePoint(0, .92), RoutePoint(1), RoutePoint(1, .08), RoutePoint(1, .081)),
            markers.keys.toList())
        val badges = markers.values.map { BusBadgeLayout(it.count) }
        assertEquals(listOf(null, "2", null, null), badges.map { it.countText })
        assertEquals(1, badges.map { it.left + it.width }.distinct().size)
    }

    @Test
    fun `refresh removes stale markers on failure then recovers and stops when cancelled`() = runTest {
        val route = sample.search("104").routes.single()
        val stops = sample.getStopsForRoute(route).mapIndexed { i, stop -> stop.copy(routeOrder = i + 1) }
        val updates = mutableListOf<BusLocations>()
        var calls = 0
        val repository = object : TransitSearchRepository by sample {
            override suspend fun getRoutePositions(route: TransitRouteCandidate): List<RouteBusPosition> {
                calls++
                if (calls == 2) error("Offline")
                if (calls == 4) awaitCancellation()
                return listOf(RouteBusPosition(calls, "A"))
            }
        }
        val job = launch {
            pollBusLocations(route, stops, repository, StandardTestDispatcher(testScheduler)) { updates += it }
        }
        runCurrent()
        assertEquals(mapOf(RoutePoint(0) to RouteMarker(1, null)), updates.last().markers)
        advanceTimeBy(30_001)
        assertTrue(updates.last().markers.isEmpty())
        assertFalse(updates.last().refreshing)
        advanceTimeBy(60_000)
        assertEquals(mapOf(RoutePoint(2) to RouteMarker(1, null)), updates.last().markers)
        advanceTimeBy(45_000)
        assertEquals("위치 조회 시간 초과", updates.last().status)
        job.cancelAndJoin()
        advanceTimeBy(90_000)
        assertEquals(4, calls)
    }

    @Test
    fun `no feed is terminal and never shows a pretend bus`() = runTest {
        val route = sample.search("104").routes.single()
        var latest = BusLocations()
        pollBusLocations(route, sample.getStopsForRoute(route), sample, StandardTestDispatcher(testScheduler)) {
            latest = it
        }
        assertFalse(latest.supported)
        assertFalse(latest.refreshing)
        assertTrue(latest.markers.isEmpty())
    }
}
