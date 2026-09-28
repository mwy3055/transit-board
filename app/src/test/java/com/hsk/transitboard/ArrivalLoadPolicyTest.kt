package com.hsk.transitboard

import com.hsk.transitboard.data.bus.ApproachingBus
import com.hsk.transitboard.data.bus.BusArrivalBoard
import com.hsk.transitboard.data.bus.BusApproachPositions
import com.hsk.transitboard.data.bus.BusDataProvider
import com.hsk.transitboard.data.bus.BusRouteArrival
import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderRouteIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitStopRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ArrivalLoadPolicyTest {
    @Test
    fun `first non-empty selection reloads arrivals`() {
        assertTrue(
            shouldReloadArrivalsForSelectionChange(
                previousPairIds = emptySet(),
                currentPairIds = setOf(1L, 2L),
            ),
        )
    }

    @Test
    fun `added route reloads arrivals`() {
        assertTrue(
            shouldReloadArrivalsForSelectionChange(
                previousPairIds = setOf(1L, 2L),
                currentPairIds = setOf(1L, 2L, 3L),
            ),
        )
    }

    @Test
    fun `deleted route does not reload arrivals`() {
        assertFalse(
            shouldReloadArrivalsForSelectionChange(
                previousPairIds = setOf(1L, 2L, 3L),
                currentPairIds = setOf(1L, 3L),
            ),
        )
    }

    @Test
    fun `reordered routes do not reload arrivals`() {
        assertFalse(
            shouldReloadArrivalsForSelectionChange(
                previousPairIds = setOf(1L, 2L, 3L),
                currentPairIds = setOf(3L, 2L, 1L),
            ),
        )
    }

    @Test
    fun `empty selection does not request a reload`() {
        assertFalse(
            shouldReloadArrivalsForSelectionChange(
                previousPairIds = setOf(1L),
                currentPairIds = emptySet(),
            ),
        )
    }

    @Test
    fun `initial arrival boards keep stops visible before route arrivals finish`() {
        val pairs = listOf(
            savedPair(id = 1L, stop = stop("09168"), route = route("104"), sortOrder = 0),
            savedPair(id = 2L, stop = stop("09168"), route = route("273"), sortOrder = 1),
            savedPair(id = 3L, stop = stop("09169"), route = route("109"), sortOrder = 2),
        )

        val boards = pairs.toInitialArrivalBoards()

        assertEquals(listOf("09168", "09169"), boards.map { it.stop.displayId })
        assertEquals(listOf(0, 0), boards.map { it.arrivals.size })
    }

    @Test
    fun `route arrival board merge reveals one route without waiting for the rest`() {
        val stop = stop("09168")
        val route104 = route("104")
        val route273 = route("273")
        val initialBoards = listOf(
            BusArrivalBoard(
                city = seoul,
                stop = stop,
                arrivals = emptyList(),
            ),
        )

        val boards = initialBoards
            .withRouteArrivalBoard(
                BusArrivalBoard(
                    city = seoul,
                    stop = stop,
                    arrivals = listOf(loadedArrival(stop = stop, route = route104)),
                ),
            )

        assertEquals(1, boards.single().arrivals.size)
        assertEquals(route104, boards.single().arrivals.single().route)
        assertEquals(emptyList<BusRouteArrival>(), boards.single().arrivals.filter { it.route == route273 })
    }

    @Test
    fun `route arrival board merge replaces an earlier route result`() {
        val stop = stop("09168")
        val route104 = route("104")
        val failed = BusRouteArrival.Failed(
            route = route104,
            throwable = IllegalStateException("temporary failure"),
        )
        val initialBoards = listOf(
            BusArrivalBoard(
                city = seoul,
                stop = stop,
                arrivals = listOf(failed),
            ),
        )

        val boards = initialBoards.withRouteArrivalBoard(
            BusArrivalBoard(
                city = seoul,
                stop = stop,
                arrivals = listOf(loadedArrival(stop = stop, route = route104)),
            ),
        )

        assertEquals(1, boards.single().arrivals.size)
        assertInstanceOf(BusRouteArrival.Loaded::class.java, boards.single().arrivals.single())
    }

    @Test
    fun `refresh keeps previous arrivals until each route responds`() {
        val stop = stop("09168")
        val route104 = route("104")
        val route273 = route("273")
        val old104 = loadedArrival(stop, route104)
        val old273 = loadedArrival(stop, route273)
        val previousBoards = listOf(
            BusArrivalBoard(city = seoul, stop = stop, arrivals = listOf(old104, old273)),
        )
        val pairs = listOf(
            savedPair(1L, stop, route104, 0),
            savedPair(2L, stop, route273, 1),
        )

        val refreshingBoards = pairs.toInitialArrivalBoards(previousBoards)

        assertEquals(listOf(old104, old273), refreshingBoards.single().arrivals)
        val updated104 = old104.copy(
            positions = old104.positions.copy(
                fetchedAtMillis = old104.positions.fetchedAtMillis + 15_000L,
                vehicles = emptyList(),
            ),
        )
        val partiallyUpdatedBoards = refreshingBoards.withRouteArrivalBoard(
            BusArrivalBoard(city = seoul, stop = stop, arrivals = listOf(updated104)),
        )
        assertEquals(listOf(updated104, old273), partiallyUpdatedBoards.single().arrivals)
        assertEquals(listOf(old104, old273), previousBoards.single().arrivals)
    }

    @Test
    fun `refresh carries only selected stops and routes while new routes wait`() {
        val selectedStop = stop("09168")
        val removedStop = stop("09169")
        val route104 = route("104")
        val removedRoute = route("273")
        val newRoute = route("109")
        val retainedArrival = loadedArrival(selectedStop, route104)
        val previousBoards = listOf(
            BusArrivalBoard(
                city = seoul,
                stop = selectedStop,
                arrivals = listOf(retainedArrival, loadedArrival(selectedStop, removedRoute)),
            ),
            BusArrivalBoard(
                city = seoul,
                stop = removedStop,
                arrivals = listOf(loadedArrival(removedStop, route104)),
            ),
        )

        val boards = listOf(
            savedPair(1L, selectedStop, route104, 0),
            savedPair(3L, selectedStop, newRoute, 1),
        ).toInitialArrivalBoards(previousBoards)

        assertEquals(selectedStop, boards.single().stop)
        assertEquals(listOf(retainedArrival), boards.single().arrivals)
        assertTrue(emptyList<SavedTransitRouteStopPair>().toInitialArrivalBoards(previousBoards).isEmpty())
    }

    @Test
    fun `refresh preserves a known empty arrival result`() {
        val stop = stop("09168")
        val route = route("104")
        val loaded = loadedArrival(stop, route)
        val emptyArrival = loaded.copy(positions = loaded.positions.copy(vehicles = emptyList()))
        val previousBoards = listOf(
            BusArrivalBoard(city = seoul, stop = stop, arrivals = listOf(emptyArrival)),
        )

        val boards = listOf(savedPair(1L, stop, route, 0)).toInitialArrivalBoards(previousBoards)

        assertEquals(listOf(emptyArrival), boards.single().arrivals)
    }

    @Test
    fun `refresh retains arrivals when the same stop display name changes`() {
        val oldStop = stop("09168")
        val renamedStop = oldStop.copy(displayName = "Updated stop name")
        val route = route("104")
        val previousArrival = loadedArrival(oldStop, route)

        val boards = listOf(savedPair(1L, renamedStop, route, 0)).toInitialArrivalBoards(
            listOf(BusArrivalBoard(city = seoul, stop = oldStop, arrivals = listOf(previousArrival))),
        )

        assertEquals(renamedStop, boards.single().stop)
        assertEquals(listOf(previousArrival), boards.single().arrivals)
    }

    private fun savedPair(
        id: Long,
        stop: TransitStopRef,
        route: TransitRouteRef,
        sortOrder: Int,
    ): SavedTransitRouteStopPair =
        SavedTransitRouteStopPair(
            id = id,
            stopCity = seoul,
            stop = stop,
            routeCity = seoul,
            route = route,
            sortOrder = sortOrder,
            createdAtMillis = 1_000L + id,
            updatedAtMillis = 1_000L + id,
        )

    private fun stop(displayId: String): TransitStopRef =
        TransitStopRef(
            displayId = displayId,
            providerIds = ProviderStopIds(seoulArsId = displayId),
        )

    private fun route(number: String): TransitRouteRef =
        TransitRouteRef(
            routeNumber = RouteNumber(number),
            providerIds = ProviderRouteIds(seoulBusRouteId = "route-$number"),
        )

    private fun loadedArrival(
        stop: TransitStopRef,
        route: TransitRouteRef,
    ): BusRouteArrival.Loaded =
        BusRouteArrival.Loaded(
            route = route,
            positions = BusApproachPositions(
                provider = BusDataProvider.SEOUL,
                city = seoul,
                routeNumber = route.routeNumber,
                stop = stop,
                providerRouteId = route.providerIds.seoulBusRouteId.orEmpty(),
                targetStopOrder = 12,
                vehicles = listOf(
                    ApproachingBus(
                        vehicleId = "BUS-${route.routeNumber.value}",
                        plateNumber = "BUS-${route.routeNumber.value}",
                        currentStopId = "STOP-11",
                        currentStopName = "Stop 11",
                        currentStopOrder = 11,
                        stopsAway = 1,
                        latitude = null,
                        longitude = null,
                        routeType = null,
                    ),
                ),
                fetchedAtMillis = 1234L,
            ),
        )

    private companion object {
        val seoul = TransitCity(
            displayName = "Seoul",
            normalizedName = "seoul",
            providerIds = ProviderCityIds(isSeoul = true),
        )
    }
}
