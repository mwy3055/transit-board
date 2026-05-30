package com.hsk.transitboard.data.bus

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FakeTransitSearchRepositoryTest {
    private val repository = FakeTransitSearchRepository()

    @Test
    fun `searches routes by route number`() = runTest {
        val result = repository.search("104")

        assertEquals(listOf("104"), result.routes.map { it.route.routeNumber.value })
        assertTrue(result.stops.isEmpty())
    }

    @Test
    fun `searches routes when number has leading zeroes`() = runTest {
        val result = repository.search("0104")

        assertEquals(listOf("104"), result.routes.map { it.route.routeNumber.value })
    }

    @Test
    fun `searches stops by stop name`() = runTest {
        val result = repository.search("삼양")

        assertEquals(listOf("09166", "09168", "09169"), result.stops.map { it.stop.displayId })
    }

    @Test
    fun `returns route stops for route candidate`() = runTest {
        val route = repository.search("152").routes.single()

        val stops = repository.getStopsForRoute(route)

        assertEquals(listOf("09166", "09168", "09169"), stops.map { it.stop.displayId })
    }

    @Test
    fun `returns stop routes for stop candidate`() = runTest {
        val stop = repository.search("09168").stops.single()

        val routes = repository.getRoutesForStop(stop)

        assertEquals(listOf("104", "109", "152"), routes.map { it.route.routeNumber.value })
    }
}
