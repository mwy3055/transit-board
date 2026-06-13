package com.hsk.transitboard.data.bus

interface TransitSearchRepository {
    suspend fun search(input: String): TransitSearchResults
    suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate>
    suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate>
}

data class TransitSearchResults(
    val routes: List<TransitRouteCandidate>,
    val stops: List<TransitStopCandidate>,
) {
    companion object {
        val Empty = TransitSearchResults(routes = emptyList(), stops = emptyList())
    }
}

data class TransitRouteCandidate(
    val city: TransitCity,
    val route: TransitRouteRef,
    val displayName: String = "${route.routeNumber.value}번",
)

data class TransitStopDirectionHint(
    val routeNumber: String,
    val destination: String,
)

data class TransitStopCandidate(
    val city: TransitCity,
    val stop: TransitStopRef,
    val directionHints: List<TransitStopDirectionHint> = emptyList(),
) {
    val displayName: String
        get() = stop.displayName ?: stop.displayId
}

data class TransitRouteStopPair(
    val stopCity: TransitCity,
    val stop: TransitStopRef,
    val routeCity: TransitCity,
    val route: TransitRouteRef,
)

class FakeTransitSearchRepository : TransitSearchRepository {
    private val city = TransitCity(
        displayName = "서울특별시",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )

    private val route104 = route(number = "104", seoulBusRouteId = "100100009")
    private val route109 = route(number = "109", seoulBusRouteId = "100100014")
    private val route152 = route(number = "152", seoulBusRouteId = "100100031")

    private val stop09166 = stop(displayId = "09166", name = "삼양동사거리")
    private val stop09167 = stop(displayId = "09167", name = "우이초교정문입구")
    private val stop09168 = stop(displayId = "09168", name = "삼양동사거리.래미안트리베라")
    private val stop09169 = stop(displayId = "09169", name = "삼양초등학교")

    private val routes = listOf(route104, route109, route152)
    private val stops = listOf(stop09166, stop09167, stop09168, stop09169)

    private val stopsByRoute = mapOf(
        route104.route.routeNumber.value to listOf(stop09166, stop09167, stop09168, stop09169),
        route109.route.routeNumber.value to listOf(stop09167, stop09168, stop09169),
        route152.route.routeNumber.value to listOf(stop09166, stop09168, stop09169),
    )

    private val routesByStop = stops.associateWith { stop ->
        routes.filter { route ->
            stopsByRoute[route.route.routeNumber.value].orEmpty().contains(stop)
        }
    }

    override suspend fun search(input: String): TransitSearchResults {
        val query = input.trim()
        if (query.isBlank()) {
            return TransitSearchResults.Empty
        }

        return TransitSearchResults(
            routes = routes.filter { it.matches(query) },
            stops = stops.filter { it.matches(query) },
        )
    }

    override suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate> =
        stopsByRoute[route.route.routeNumber.value].orEmpty()

    override suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate> =
        routesByStop[stop].orEmpty()

    private fun route(
        number: String,
        seoulBusRouteId: String,
        routeTypeCode: String = SEOUL_TRUNK_ROUTE_TYPE,
    ): TransitRouteCandidate =
        TransitRouteCandidate(
            city = city,
            route = TransitRouteRef(
                routeNumber = RouteNumber(number),
                providerIds = ProviderRouteIds(seoulBusRouteId = seoulBusRouteId),
                routeType = TransitRouteType(
                    provider = BusDataProvider.SEOUL,
                    code = routeTypeCode,
                ),
            ),
        )

    private fun stop(
        displayId: String,
        name: String,
    ): TransitStopCandidate =
        TransitStopCandidate(
            city = city,
            stop = TransitStopRef(
                displayId = displayId,
                displayName = name,
                providerIds = ProviderStopIds(seoulArsId = displayId),
            ),
        )

    private fun TransitRouteCandidate.matches(query: String): Boolean =
        route.routeNumber.value.contains(query.normalizedRouteQuery(), ignoreCase = true) ||
            displayName.contains(query, ignoreCase = true)

    private fun TransitStopCandidate.matches(query: String): Boolean =
        stop.displayId.contains(query, ignoreCase = true) ||
            displayName.contains(query, ignoreCase = true)

    private fun String.normalizedRouteQuery(): String =
        if (all(Char::isDigit)) {
            trimStart('0').ifBlank { this }
        } else {
            this
        }

    private companion object {
        const val SEOUL_TRUNK_ROUTE_TYPE = "3"
    }
}
