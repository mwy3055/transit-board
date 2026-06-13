package com.hsk.transitboard.data.bus

interface BusArrivalRepository {
    suspend fun getArrivals(query: BusArrivalQuery): BusArrivalBoard
}

data class BusArrivalQuery(
    val city: TransitCity,
    val stop: TransitStopRef,
    val routes: List<TransitRouteRef>,
    val maxVehiclesPerRoute: Int = BusApproachQuery.DEFAULT_MAX_VEHICLES,
) {
    init {
        require(routes.isNotEmpty()) { "routes must not be empty." }
        require(maxVehiclesPerRoute > 0) { "maxVehiclesPerRoute must be greater than 0." }
    }

    internal val limitedVehicleCount: Int
        get() = maxVehiclesPerRoute.coerceIn(
            minimumValue = 1,
            maximumValue = BusApproachQuery.MAX_SUPPORTED_VEHICLES,
        )
}

data class TransitRouteRef(
    val routeNumber: RouteNumber,
    val providerIds: ProviderRouteIds = ProviderRouteIds(),
    val routeType: TransitRouteType? = null,
)

data class BusArrivalBoard(
    val city: TransitCity,
    val stop: TransitStopRef,
    val arrivals: List<BusRouteArrival>,
)

sealed interface BusRouteArrival {
    val route: TransitRouteRef

    data class Loaded(
        override val route: TransitRouteRef,
        val positions: BusApproachPositions,
    ) : BusRouteArrival

    data class Failed(
        override val route: TransitRouteRef,
        val throwable: Throwable,
    ) : BusRouteArrival
}

class DefaultBusArrivalRepository(
    private val seoulDataStore: BusStopDataStore? = null,
    private val gbisDataStore: BusStopDataStore? = null,
    private val tagoDataStore: BusStopDataStore? = null,
) : BusArrivalRepository {
    override suspend fun getArrivals(query: BusArrivalQuery): BusArrivalBoard =
        BusArrivalBoard(
            city = query.city,
            stop = query.stop,
            arrivals = query.routes.map { route ->
                getRouteArrival(query, route)
            },
        )

    private suspend fun getRouteArrival(
        query: BusArrivalQuery,
        route: TransitRouteRef,
    ): BusRouteArrival =
        runCatching {
            selectDataStore(query).getApproachingBuses(
                BusApproachQuery(
                    city = query.city,
                    routeNumber = route.routeNumber,
                    stop = query.stop,
                    providerRouteIds = route.providerIds,
                    maxVehicles = query.limitedVehicleCount,
                ),
            )
        }.fold(
            onSuccess = { BusRouteArrival.Loaded(route = route, positions = it) },
            onFailure = { BusRouteArrival.Failed(route = route, throwable = it) },
        )

    private fun selectDataStore(query: BusArrivalQuery): BusStopDataStore {
        val provider = selectProvider(query)
        return when (provider) {
            BusDataProvider.SEOUL -> seoulDataStore
            BusDataProvider.GBIS -> gbisDataStore
            BusDataProvider.TAGO -> tagoDataStore
        } ?: throw BusArrivalRepositoryException(
            reason = BusArrivalRepositoryException.Reason.MissingDataStore(provider),
            message = "$provider bus data store is not configured.",
        )
    }

    private fun selectProvider(query: BusArrivalQuery): BusDataProvider =
        when {
            query.stop.providerIds.seoulArsId.hasText() -> BusDataProvider.SEOUL

            query.stop.providerIds.gbisStationId.hasText() -> BusDataProvider.GBIS

            query.stop.providerIds.tagoNodeId.hasText() &&
                query.city.providerIds.tagoCityCode.hasText() -> BusDataProvider.TAGO

            else -> throw BusArrivalRepositoryException(
                reason = BusArrivalRepositoryException.Reason.UnsupportedStop(
                    city = query.city,
                    stop = query.stop,
                ),
                message = "No bus data provider can handle stop ${query.stop.displayId}.",
            )
        }

    private fun String?.hasText(): Boolean =
        !isNullOrBlank()
}

class BusArrivalRepositoryException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    sealed interface Reason {
        data class MissingDataStore(
            val provider: BusDataProvider,
        ) : Reason

        data class UnsupportedStop(
            val city: TransitCity,
            val stop: TransitStopRef,
        ) : Reason
    }
}
