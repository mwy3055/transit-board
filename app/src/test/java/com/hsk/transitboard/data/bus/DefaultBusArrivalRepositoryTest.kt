package com.hsk.transitboard.data.bus

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class DefaultBusArrivalRepositoryTest {
    @Test
    fun `loads multiple routes through the selected provider store`() = runTest {
        val seoulStore = FakeBusStopDataStore { query ->
            positionsFor(query, provider = BusDataProvider.SEOUL)
        }
        val repository = DefaultBusArrivalRepository(seoulDataStore = seoulStore)

        val board = repository.getArrivals(
            seoulArrivalQuery(
                routes = listOf(
                    TransitRouteRef(
                        routeNumber = RouteNumber("104"),
                        providerIds = ProviderRouteIds(seoulBusRouteId = "100100009"),
                    ),
                    TransitRouteRef(RouteNumber("273")),
                ),
                maxVehiclesPerRoute = 5,
            ),
        )

        assertEquals(listOf("104", "273"), seoulStore.queries.map { it.routeNumber.value })
        assertEquals(listOf(2, 2), seoulStore.queries.map { it.maxVehicles })
        assertEquals("100100009", seoulStore.queries.first().providerRouteIds.seoulBusRouteId)
        assertEquals(2, board.arrivals.size)

        val first = assertInstanceOf(BusRouteArrival.Loaded::class.java, board.arrivals[0])
        val second = assertInstanceOf(BusRouteArrival.Loaded::class.java, board.arrivals[1])
        assertEquals("104", first.positions.routeNumber.value)
        assertEquals("273", second.positions.routeNumber.value)
    }

    @Test
    fun `keeps successful routes when another route fails`() = runTest {
        val failure = BusStopDataException(
            reason = BusStopDataException.Reason.RouteNotFound(
                provider = BusDataProvider.SEOUL,
                routeNumber = "273",
            ),
            message = "Route not found.",
        )
        val seoulStore = FakeBusStopDataStore { query ->
            if (query.routeNumber.value == "273") {
                throw failure
            }
            positionsFor(query, provider = BusDataProvider.SEOUL)
        }
        val repository = DefaultBusArrivalRepository(seoulDataStore = seoulStore)

        val board = repository.getArrivals(
            seoulArrivalQuery(
                routes = listOf(
                    TransitRouteRef(RouteNumber("104")),
                    TransitRouteRef(RouteNumber("273")),
                ),
            ),
        )

        assertInstanceOf(BusRouteArrival.Loaded::class.java, board.arrivals[0])
        val failed = assertInstanceOf(BusRouteArrival.Failed::class.java, board.arrivals[1])
        assertEquals(failure, failed.throwable)
    }

    @Test
    fun `uses TAGO store when the stop and city have TAGO ids`() = runTest {
        val tagoStore = FakeBusStopDataStore { query ->
            positionsFor(query, provider = BusDataProvider.TAGO)
        }
        val repository = DefaultBusArrivalRepository(tagoDataStore = tagoStore)

        val board = repository.getArrivals(tagoArrivalQuery())

        assertEquals(1, tagoStore.queries.size)
        assertEquals("202", tagoStore.queries.single().routeNumber.value)
        val loaded = assertInstanceOf(BusRouteArrival.Loaded::class.java, board.arrivals.single())
        assertEquals(BusDataProvider.TAGO, loaded.positions.provider)
    }

    @Test
    fun `uses GBIS store when the stop has a GBIS id`() = runTest {
        val gbisStore = FakeBusStopDataStore { query ->
            positionsFor(query, provider = BusDataProvider.GBIS)
        }
        val repository = DefaultBusArrivalRepository(gbisDataStore = gbisStore)

        val board = repository.getArrivals(gbisArrivalQuery())

        assertEquals(1, gbisStore.queries.size)
        assertEquals("88", gbisStore.queries.single().routeNumber.value)
        assertEquals("ROUTE-88", gbisStore.queries.single().providerRouteIds.gbisRouteId)
        val loaded = assertInstanceOf(BusRouteArrival.Loaded::class.java, board.arrivals.single())
        assertEquals(BusDataProvider.GBIS, loaded.positions.provider)
    }

    @Test
    fun `returns a route failure when the selected provider store is not configured`() = runTest {
        val repository = DefaultBusArrivalRepository()

        val board = repository.getArrivals(seoulArrivalQuery())

        val failed = assertInstanceOf(BusRouteArrival.Failed::class.java, board.arrivals.single())
        val exception = assertInstanceOf(BusArrivalRepositoryException::class.java, failed.throwable)
        val reason = assertInstanceOf(
            BusArrivalRepositoryException.Reason.MissingDataStore::class.java,
            exception.reason,
        )
        assertEquals(BusDataProvider.SEOUL, reason.provider)
    }

    private class FakeBusStopDataStore(
        private val resultFor: (BusApproachQuery) -> BusApproachPositions,
    ) : BusStopDataStore {
        val queries = mutableListOf<BusApproachQuery>()

        override suspend fun getApproachingBuses(query: BusApproachQuery): BusApproachPositions {
            queries += query
            return resultFor(query)
        }
    }

    private fun seoulArrivalQuery(
        routes: List<TransitRouteRef> = listOf(TransitRouteRef(RouteNumber("104"))),
        maxVehiclesPerRoute: Int = 2,
    ): BusArrivalQuery =
        BusArrivalQuery(
            city = TransitCity(
                displayName = "Seoul",
                normalizedName = "seoul",
                providerIds = ProviderCityIds(isSeoul = true),
            ),
            stop = TransitStopRef(
                displayId = "09168",
                providerIds = ProviderStopIds(seoulArsId = "09168"),
            ),
            routes = routes,
            maxVehiclesPerRoute = maxVehiclesPerRoute,
        )

    private fun tagoArrivalQuery(): BusArrivalQuery =
        BusArrivalQuery(
            city = TransitCity(
                displayName = "Daejeon",
                providerIds = ProviderCityIds(tagoCityCode = "25"),
            ),
            stop = TransitStopRef(
                displayId = "NODE-4",
                providerIds = ProviderStopIds(tagoNodeId = "NODE-4"),
            ),
            routes = listOf(TransitRouteRef(RouteNumber("202"))),
        )

    private fun gbisArrivalQuery(): BusArrivalQuery =
        BusArrivalQuery(
            city = TransitCity(
                displayName = "Bucheon",
                providerIds = ProviderCityIds(gbisAreaId = "2"),
            ),
            stop = TransitStopRef(
                displayId = "STATION-4",
                providerIds = ProviderStopIds(gbisStationId = "STATION-4"),
            ),
            routes = listOf(
                TransitRouteRef(
                    routeNumber = RouteNumber("88"),
                    providerIds = ProviderRouteIds(gbisRouteId = "ROUTE-88"),
                ),
            ),
        )

    private fun positionsFor(
        query: BusApproachQuery,
        provider: BusDataProvider,
    ): BusApproachPositions =
        BusApproachPositions(
            provider = provider,
            city = query.city,
            routeNumber = query.routeNumber,
            stop = query.stop,
            providerRouteId = "${provider.name}-${query.routeNumber.value}",
            targetStopOrder = 12,
            vehicles = listOf(
                approachingBus(order = 11, stopsAway = 1),
                approachingBus(order = 10, stopsAway = 2),
            ),
            fetchedAtMillis = 1234L,
        )

    private fun approachingBus(
        order: Int,
        stopsAway: Int,
    ): ApproachingBus =
        ApproachingBus(
            vehicleId = "BUS-$order",
            plateNumber = "BUS-$order",
            currentStopId = "STOP-$order",
            currentStopName = "Stop $order",
            currentStopOrder = order,
            stopsAway = stopsAway,
            latitude = null,
            longitude = null,
            routeType = null,
        )
}
