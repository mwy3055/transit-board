package com.hsk.transitboard.data.bus

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CompositeTransitSearchRepositoryTest {
    @Test
    fun `enriches Seoul Gyeonggi route hint with GBIS route type`() = runTest {
        val seoulRoute = route(
            city = gyeonggiHint,
            number = "4104\uC6A9\uC778",
            displayName = "4104\uC6A9\uC778 (Start -> End)",
            seoulBusRouteId = "seoul-4104",
            routeType = TransitRouteType(provider = BusDataProvider.SEOUL, code = "8"),
        )
        val gbisRoute = route(
            city = yongin,
            number = "4104",
            displayName = "4104 (Start -> End)",
            gbisRouteId = "gbis-4104",
            routeType = TransitRouteType(
                provider = BusDataProvider.GBIS,
                code = "11",
                name = "\uC9C1\uD589\uC88C\uC11D\uD615\uC2DC\uB0B4\uBC84\uC2A4",
            ),
        )
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(searchResults = TransitSearchResults(listOf(seoulRoute), emptyList())),
            gyeonggiRepository = StubTransitSearchRepository(searchResults = TransitSearchResults(listOf(gbisRoute), emptyList())),
        )

        val routes = repository.search("4104").routes

        assertEquals(listOf("4104\uC6A9\uC778"), routes.map { it.route.routeNumber.value })
        assertEquals("seoul-4104", routes.single().route.providerIds.seoulBusRouteId)
        assertEquals("gbis-4104", routes.single().route.providerIds.gbisRouteId)
        assertEquals(gbisRoute.route.routeType, routes.single().route.routeType)
    }

    @Test
    fun `keeps Seoul regional route when supplemental lookup fails`() = runTest {
        val seoulRoute = route(
            city = gyeonggiHint,
            number = "4104\uC6A9\uC778",
            seoulBusRouteId = "seoul-4104",
            routeType = TransitRouteType(provider = BusDataProvider.SEOUL, code = "8"),
        )
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(searchResults = TransitSearchResults(listOf(seoulRoute), emptyList())),
            gyeonggiRepository = ThrowingTransitSearchRepository,
        )

        val routes = repository.search("4104").routes

        assertEquals(listOf("4104\uC6A9\uC778"), routes.map { it.route.routeNumber.value })
        assertEquals(TransitRouteType(provider = BusDataProvider.SEOUL, code = "8"), routes.single().route.routeType)
    }

    @Test
    fun `keeps Seoul route when supplemental lookup is slow`() = runTest {
        val seoulRoute = route(
            city = gyeonggiHint,
            number = "4104\uC6A9\uC778",
            seoulBusRouteId = "seoul-4104",
            routeType = TransitRouteType(provider = BusDataProvider.SEOUL, code = "8"),
        )
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(searchResults = TransitSearchResults(listOf(seoulRoute), emptyList())),
            gyeonggiRepository = SlowTransitSearchRepository,
            supplementalTimeoutMillis = 5L,
        )

        val routes = repository.search("4104").routes

        assertEquals(listOf("4104\uC6A9\uC778"), routes.map { it.route.routeNumber.value })
        assertEquals(TransitRouteType(provider = BusDataProvider.SEOUL, code = "8"), routes.single().route.routeType)
    }

    @Test
    fun `adds direct regional routes when Seoul has no same route number`() = runTest {
        val gbisRoute = route(
            city = bucheon,
            number = "88",
            gbisRouteId = "gbis-88",
            routeType = TransitRouteType(
                provider = BusDataProvider.GBIS,
                code = "13",
                name = "\uC77C\uBC18\uD615\uC2DC\uB0B4\uBC84\uC2A4",
            ),
        )
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(searchResults = TransitSearchResults.Empty),
            gyeonggiRepository = StubTransitSearchRepository(searchResults = TransitSearchResults(listOf(gbisRoute), emptyList())),
        )

        val routes = repository.search("88").routes

        assertEquals(listOf("88"), routes.map { it.route.routeNumber.value })
        assertEquals(BusDataProvider.GBIS, routes.single().route.routeType?.provider)
    }

    @Test
    fun `sorts exact route number before api result order`() = runTest {
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(
                searchResults = TransitSearchResults(
                    routes = listOf(
                        route(city = seoul, number = "6104"),
                        route(city = seoul, number = "104"),
                        route(city = gyeonggiHint, number = "4104"),
                        route(city = yongin, number = "H104"),
                    ),
                    stops = emptyList(),
                ),
            ),
        )

        val routes = repository.search("104").routes

        assertEquals(listOf("104", "6104", "4104", "H104"), routes.map { it.route.routeNumber.value })
    }

    @Test
    fun `sorts remaining route results by edit distance`() = runTest {
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(
                searchResults = TransitSearchResults(
                    routes = listOf(
                        route(city = seoul, number = "152"),
                        route(city = seoul, number = "6104"),
                    ),
                    stops = emptyList(),
                ),
            ),
        )

        val routes = repository.search("104").routes

        assertEquals(listOf("6104", "152"), routes.map { it.route.routeNumber.value })
    }

    @Test
    fun `treats regional suffix as exact route number match`() = runTest {
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(
                searchResults = TransitSearchResults(
                    routes = listOf(
                        route(city = gyeonggiHint, number = "5104"),
                        route(city = gyeonggiHint, number = "4104\uC6A9\uC778"),
                    ),
                    stops = emptyList(),
                ),
            ),
        )

        val routes = repository.search("4104").routes

        assertEquals(listOf("4104\uC6A9\uC778", "5104"), routes.map { it.route.routeNumber.value })
    }

    @Test
    fun `sorts route number matches when search has leading zeroes`() = runTest {
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(
                searchResults = TransitSearchResults(
                    routes = listOf(
                        route(city = seoul, number = "6104"),
                        route(city = seoul, number = "104"),
                    ),
                    stops = emptyList(),
                ),
            ),
        )

        val routes = repository.search("0104").routes

        assertEquals(listOf("104", "6104"), routes.map { it.route.routeNumber.value })
    }

    @Test
    fun `prefers numeric route ties for numeric searches`() = runTest {
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(
                searchResults = TransitSearchResults(
                    routes = listOf(
                        route(city = yongin, number = "H104"),
                        route(city = seoul, number = "6104"),
                    ),
                    stops = emptyList(),
                ),
            ),
        )

        val routes = repository.search("104").routes

        assertEquals(listOf("6104", "H104"), routes.map { it.route.routeNumber.value })
    }

    @Test
    fun `enriches route options while preserving arrival previews and order`() = runTest {
        val regionalRoute = route(
            city = gyeonggiHint,
            number = "4104\uC6A9\uC778",
            seoulBusRouteId = "seoul-4104",
            routeType = TransitRouteType(provider = BusDataProvider.SEOUL, code = "8"),
        )
        val seoulRoute = route(city = seoul, number = "104", seoulBusRouteId = "seoul-104")
        val regionalPreview = StopRouteArrivalPreview("3 minutes", "10 minutes")
        val seoulPreview = StopRouteArrivalPreview(primaryMessage = "Approaching")
        val gbisRoute = route(
            city = yongin,
            number = "4104",
            gbisRouteId = "gbis-4104",
            routeType = TransitRouteType(provider = BusDataProvider.GBIS, code = "11"),
        )
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(
                routeOptionsForStop = listOf(
                    TransitRouteAtStop(regionalRoute, regionalPreview),
                    TransitRouteAtStop(seoulRoute, seoulPreview),
                ),
            ),
            gyeonggiRepository = StubTransitSearchRepository(
                searchResults = TransitSearchResults(routes = listOf(gbisRoute), stops = emptyList()),
            ),
        )

        val options = repository.getRouteOptionsForStop(seoulStop)

        assertEquals(listOf("4104\uC6A9\uC778", "104"), options.map { it.route.route.routeNumber.value })
        assertEquals(listOf(regionalPreview, seoulPreview), options.map { it.arrivalPreview })
        assertEquals("gbis-4104", options.first().route.route.providerIds.gbisRouteId)
        assertEquals(gbisRoute.route.routeType, options.first().route.route.routeType)
    }

    @Test
    fun `keeps route option previews and order when enrichment fails`() = runTest {
        val firstPreview = StopRouteArrivalPreview(primaryMessage = "3 minutes")
        val secondPreview = StopRouteArrivalPreview(secondaryMessage = "12 minutes")
        val repository = CompositeTransitSearchRepository(
            primary = StubTransitSearchRepository(
                routeOptionsForStop = listOf(
                    TransitRouteAtStop(
                        route(
                            city = gyeonggiHint,
                            number = "4104\uC6A9\uC778",
                            seoulBusRouteId = "seoul-4104",
                            routeType = TransitRouteType(provider = BusDataProvider.SEOUL, code = "8"),
                        ),
                        firstPreview,
                    ),
                    TransitRouteAtStop(route(city = seoul, number = "104"), secondPreview),
                ),
            ),
            gyeonggiRepository = ThrowingTransitSearchRepository,
        )

        val options = repository.getRouteOptionsForStop(seoulStop)

        assertEquals(listOf("4104\uC6A9\uC778", "104"), options.map { it.route.route.routeNumber.value })
        assertEquals(listOf(firstPreview, secondPreview), options.map { it.arrivalPreview })
    }

    private class StubTransitSearchRepository(
        private val searchResults: TransitSearchResults = TransitSearchResults.Empty,
        private val stops: List<TransitStopCandidate> = emptyList(),
        private val routesForStop: List<TransitRouteCandidate> = emptyList(),
        private val routeOptionsForStop: List<TransitRouteAtStop>? = null,
    ) : TransitSearchRepository {
        override suspend fun search(input: String): TransitSearchResults = searchResults
        override suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate> = stops
        override suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate> = routesForStop
        override suspend fun getRouteOptionsForStop(stop: TransitStopCandidate): List<TransitRouteAtStop> =
            routeOptionsForStop ?: routesForStop.map { route -> TransitRouteAtStop(route) }
    }

    private object ThrowingTransitSearchRepository : TransitSearchRepository {
        override suspend fun search(input: String): TransitSearchResults =
            throw BusStopDataException(
                reason = BusStopDataException.Reason.Network(BusDataProvider.GBIS),
                message = "network failed",
            )

        override suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate> =
            emptyList()

        override suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate> =
            emptyList()
    }

    private object SlowTransitSearchRepository : TransitSearchRepository {
        override suspend fun search(input: String): TransitSearchResults {
            delay(1_000L)
            return TransitSearchResults.Empty
        }

        override suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate> =
            emptyList()

        override suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate> =
            emptyList()
    }

    private fun route(
        city: TransitCity,
        number: String,
        displayName: String = "$number\uBC88",
        seoulBusRouteId: String? = null,
        gbisRouteId: String? = null,
        routeType: TransitRouteType? = null,
    ): TransitRouteCandidate =
        TransitRouteCandidate(
            city = city,
            route = TransitRouteRef(
                routeNumber = RouteNumber(number),
                providerIds = ProviderRouteIds(
                    seoulBusRouteId = seoulBusRouteId,
                    gbisRouteId = gbisRouteId,
                ),
                routeType = routeType,
            ),
            displayName = displayName,
        )

    private val gyeonggiHint = TransitCity(
        displayName = "\uACBD\uAE30",
        normalizedName = "gyeonggi",
    )

    private val seoul = TransitCity(
        displayName = "\uC11C\uC6B8",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )

    private val seoulStop = TransitStopCandidate(
        city = seoul,
        stop = TransitStopRef(displayId = "09168"),
    )

    private val yongin = TransitCity(
        displayName = "\uC6A9\uC778",
        normalizedName = "yongin",
        providerIds = ProviderCityIds(gbisAreaId = "2"),
    )

    private val bucheon = TransitCity(
        displayName = "\uBD80\uCC9C",
        normalizedName = "bucheon",
        providerIds = ProviderCityIds(gbisAreaId = "2"),
    )
}
