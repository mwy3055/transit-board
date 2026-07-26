package com.hsk.transitboard

import com.hsk.transitboard.data.bus.GeoCoordinate
import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderRouteIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.SavedTransitPairRepository
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitSearchRepository
import com.hsk.transitboard.data.bus.TransitSearchResults
import com.hsk.transitboard.data.bus.TransitStopCandidate
import com.hsk.transitboard.data.bus.TransitStopRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StopLocationBackfillTest {
    @Test
    fun `resolves every missing stop while fetching a shared route once`() = runTest {
        val route = route("104", "route-104")
        val firstStop = stop("09168")
        val secondStop = stop("09169")
        val firstLocation = GeoCoordinate(37.618, 127.021)
        val secondLocation = GeoCoordinate(37.619, 127.022)
        val searchRepository = RecordingSearchRepository(
            stops = listOf(
                TransitStopCandidate(seoul, firstStop, stopLocation = firstLocation),
                TransitStopCandidate(seoul, secondStop, stopLocation = secondLocation),
            ),
        )
        val savedRepository = RecordingSavedRepository()

        val result = backfillMissingStopLocations(
            pairs = listOf(
                savedPair(1L, firstStop, route, sortOrder = 0),
                savedPair(2L, secondStop, route, sortOrder = 1),
            ),
            searchRepository = searchRepository,
            savedPairRepository = savedRepository,
        )

        assertEquals(1, searchRepository.routeRequestCount)
        assertEquals(
            listOf(firstStop to firstLocation, secondStop to secondLocation),
            savedRepository.updatedStops,
        )
        assertEquals(2, result.resolvedStopCount)
        assertEquals(0, result.unresolvedStopCount)
        assertEquals(0, result.failedRouteCount)
    }

    @Test
    fun `keeps a stop unresolved when providers return no coordinates`() = runTest {
        val targetStop = stop("09168")
        val searchRepository = RecordingSearchRepository(
            stops = listOf(TransitStopCandidate(seoul, targetStop)),
        )
        val savedRepository = RecordingSavedRepository()

        val result = backfillMissingStopLocations(
            pairs = listOf(savedPair(1L, targetStop, route("104", "route-104"), 0)),
            searchRepository = searchRepository,
            savedPairRepository = savedRepository,
        )

        assertEquals(0, result.resolvedStopCount)
        assertEquals(1, result.unresolvedStopCount)
        assertEquals(emptyList<Pair<TransitStopRef, GeoCoordinate>>(), savedRepository.updatedStops)
    }

    @Test
    fun `fills a partially populated stop group without another provider request`() = runTest {
        val targetStop = stop("09168")
        val targetRoute = route("104", "route-104")
        val existingLocation = GeoCoordinate(37.618, 127.021)
        val searchRepository = RecordingSearchRepository(stops = emptyList())
        val savedRepository = RecordingSavedRepository()

        val result = backfillMissingStopLocations(
            pairs = listOf(
                savedPair(
                    id = 1L,
                    stop = targetStop,
                    route = targetRoute,
                    sortOrder = 0,
                    stopLocation = existingLocation,
                ),
                savedPair(
                    id = 2L,
                    stop = targetStop,
                    route = route("109", "route-109"),
                    sortOrder = 1,
                ),
            ),
            searchRepository = searchRepository,
            savedPairRepository = savedRepository,
        )

        assertEquals(0, searchRepository.routeRequestCount)
        assertEquals(listOf(targetStop to existingLocation), savedRepository.updatedStops)
        assertEquals(1, result.resolvedStopCount)
        assertEquals(0, result.unresolvedStopCount)
    }

    @Test
    fun `matches an ars-only saved stop after its station id is enriched`() = runTest {
        val arsOnlyStop = stop("09168")
        val enrichedStop = arsOnlyStop.copy(
            providerIds = ProviderStopIds(
                seoulArsId = "09168",
                seoulStationId = "station-09168",
            ),
        )
        val stopLocation = GeoCoordinate(37.618, 127.021)
        val searchRepository = RecordingSearchRepository(
            stops = listOf(
                TransitStopCandidate(seoul, enrichedStop, stopLocation = stopLocation),
            ),
        )
        val savedRepository = RecordingSavedRepository()

        val result = backfillMissingStopLocations(
            pairs = listOf(savedPair(1L, arsOnlyStop, route("104", "route-104"), 0)),
            searchRepository = searchRepository,
            savedPairRepository = savedRepository,
        )

        assertEquals(listOf(enrichedStop to stopLocation), savedRepository.updatedStops)
        assertEquals(1, result.resolvedStopCount)
        assertEquals(0, result.unresolvedStopCount)
    }

    private class RecordingSearchRepository(
        private val stops: List<TransitStopCandidate>,
    ) : TransitSearchRepository {
        var routeRequestCount = 0

        override suspend fun search(input: String): TransitSearchResults = TransitSearchResults.Empty

        override suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate> {
            routeRequestCount += 1
            return stops
        }

        override suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate> =
            emptyList()
    }

    private class RecordingSavedRepository : SavedTransitPairRepository {
        val updatedStops = mutableListOf<Pair<TransitStopRef, GeoCoordinate>>()

        override fun observePairs(): Flow<List<SavedTransitRouteStopPair>> = flowOf(emptyList())

        override suspend fun upsertPair(pair: TransitRouteStopPair): Long = 0L

        override suspend fun updateStopLocation(
            stopCity: TransitCity,
            stop: TransitStopRef,
            stopLocation: GeoCoordinate,
        ) {
            updatedStops += stop to stopLocation
        }

        override suspend fun reorderPairs(pairs: List<SavedTransitRouteStopPair>) = Unit

        override suspend fun deletePair(id: Long) = Unit
    }

    private fun savedPair(
        id: Long,
        stop: TransitStopRef,
        route: TransitRouteRef,
        sortOrder: Int,
        stopLocation: GeoCoordinate? = null,
    ): SavedTransitRouteStopPair =
        SavedTransitRouteStopPair(
            id = id,
            stopCity = seoul,
            stop = stop,
            routeCity = seoul,
            route = route,
            sortOrder = sortOrder,
            createdAtMillis = 0L,
            updatedAtMillis = 0L,
            stopLocation = stopLocation,
        )

    private fun stop(displayId: String): TransitStopRef =
        TransitStopRef(
            displayId = displayId,
            displayName = "Stop $displayId",
            providerIds = ProviderStopIds(seoulArsId = displayId),
        )

    private fun route(number: String, id: String): TransitRouteRef =
        TransitRouteRef(
            routeNumber = RouteNumber(number),
            providerIds = ProviderRouteIds(seoulBusRouteId = id),
        )

    private val seoul = TransitCity(
        displayName = "서울특별시",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )
}
