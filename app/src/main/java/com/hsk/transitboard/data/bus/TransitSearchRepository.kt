package com.hsk.transitboard.data.bus

interface TransitSearchRepository {
    suspend fun search(input: String): TransitSearchResults
    suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate>
    // null means this source does not offer a location feed. An empty list is a valid response.
    suspend fun getRoutePositions(route: TransitRouteCandidate): List<RouteBusPosition>? = null
    suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate>
    suspend fun getRouteOptionsForStop(stop: TransitStopCandidate): List<TransitRouteAtStop> =
        getRoutesForStop(stop).map { route -> TransitRouteAtStop(route = route) }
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

data class TransitRouteAtStop(
    val route: TransitRouteCandidate,
    val arrivalPreview: StopRouteArrivalPreview? = null,
)

data class StopRouteArrivalPreview(
    val primaryMessage: String? = null,
    val secondaryMessage: String? = null,
)

data class TransitStopDirectionHint(
    val routeNumber: String,
    val destination: String,
)

data class GeoCoordinate(
    val latitude: Double,
    val longitude: Double,
) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0) {
            "latitude must be finite and between -90 and 90."
        }
        require(longitude.isFinite() && longitude in -180.0..180.0) {
            "longitude must be finite and between -180 and 180."
        }
    }
}

data class TransitStopCandidate(
    val city: TransitCity,
    val stop: TransitStopRef,
    val directionHints: List<TransitStopDirectionHint> = emptyList(),
    val stopLocation: GeoCoordinate? = null,
    val routeOrder: Int? = null,
    val sectionId: String? = null,
    val direction: String? = null,
    val isTurnaround: Boolean = false,
) {
    val displayName: String
        get() = stop.displayName ?: stop.displayId
}

data class RouteBusPosition(
    val order: Int?,
    val vehicleId: String?,
    val stopId: String? = null,
    val sectionId: String? = null,
    val atStop: Boolean? = null,
    val fromArrival: Boolean = false,
    // Fraction travelled along the section ending at the matched stop.
    val sectionProgress: Double? = null,
    val vehicleLocation: GeoCoordinate? = null,
    val remainingSeats: Int? = null,
)

data class TransitRouteStopPair(
    val stopCity: TransitCity,
    val stop: TransitStopRef,
    val routeCity: TransitCity,
    val route: TransitRouteRef,
    val stopLocation: GeoCoordinate? = null,
)

internal fun geoCoordinateOrNull(
    latitude: Double?,
    longitude: Double?,
): GeoCoordinate? {
    if (latitude == null || longitude == null) {
        return null
    }

    return runCatching {
        GeoCoordinate(latitude = latitude, longitude = longitude)
    }.getOrNull()
}

class FakeTransitSearchRepository : TransitSearchRepository {
    private val city = TransitCity(
        displayName = "서울특별시",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )

    private val route104 = route(number = "104", seoulBusRouteId = "100100009")
    private val route109 = route(number = "109", seoulBusRouteId = "100100014")
    private val route152 = route(number = "152", seoulBusRouteId = "100100031")

    private val stop09166 = stop("09166", "삼양동사거리", 37.6211, 127.0202)
    private val stop09167 = stop("09167", "우이초교정문입구", 37.6220, 127.0197)
    private val stop09168 = stop("09168", "삼양동사거리.래미안트리베라", 37.6204, 127.0189)
    private val stop09169 = stop("09169", "삼양초등학교", 37.6195, 127.0184)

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
        latitude: Double,
        longitude: Double,
    ): TransitStopCandidate =
        TransitStopCandidate(
            city = city,
            stop = TransitStopRef(
                displayId = displayId,
                displayName = name,
                providerIds = ProviderStopIds(seoulArsId = displayId),
            ),
            stopLocation = GeoCoordinate(latitude = latitude, longitude = longitude),
        )

    private fun TransitRouteCandidate.matches(query: String): Boolean =
        route.routeNumber.value.contains(query.withoutLeadingZeroesIfNumeric(), ignoreCase = true) ||
            displayName.contains(query, ignoreCase = true)

    private fun TransitStopCandidate.matches(query: String): Boolean =
        stop.displayId.contains(query, ignoreCase = true) ||
            displayName.contains(query, ignoreCase = true)

    private companion object {
        const val SEOUL_TRUNK_ROUTE_TYPE = "3"
    }
}
