package com.hsk.transitboard.data.bus

interface BusStopDataStore {
    suspend fun getApproachingBuses(query: BusApproachQuery): BusApproachPositions
}

data class BusApproachQuery(
    val city: TransitCity,
    val routeNumber: RouteNumber,
    val stop: TransitStopRef,
    val providerRouteIds: ProviderRouteIds = ProviderRouteIds(),
    val maxVehicles: Int = DEFAULT_MAX_VEHICLES,
) {
    init {
        require(maxVehicles > 0) { "maxVehicles must be greater than 0." }
    }

    internal val limitedVehicleCount: Int
        get() = maxVehicles.coerceIn(1, MAX_SUPPORTED_VEHICLES)

    companion object {
        const val DEFAULT_MAX_VEHICLES = 2
        const val MAX_SUPPORTED_VEHICLES = 2
    }
}

data class TransitCity(
    val displayName: String,
    val normalizedName: String = displayName.trim(),
    val providerIds: ProviderCityIds = ProviderCityIds(),
) {
    init {
        require(displayName.isNotBlank()) { "displayName must not be blank." }
        require(normalizedName.isNotBlank()) { "normalizedName must not be blank." }
    }
}

data class ProviderCityIds(
    val tagoCityCode: String? = null,
    val gbisAreaId: String? = null,
    val isSeoul: Boolean = false,
)

@JvmInline
value class RouteNumber(val value: String) {
    init {
        require(value.isNotBlank()) { "route number must not be blank." }
    }
}

internal fun String.withoutLeadingZeroesIfNumeric(): String =
    if (all(Char::isDigit)) {
        trimStart('0').ifBlank { this }
    } else {
        this
    }

data class TransitStopRef(
    val displayId: String,
    val displayName: String? = null,
    val providerIds: ProviderStopIds = ProviderStopIds(),
) {
    init {
        require(displayId.isNotBlank()) { "displayId must not be blank." }
    }
}

data class ProviderStopIds(
    val tagoNodeId: String? = null,
    val seoulArsId: String? = null,
    val seoulStationId: String? = null,
    val gbisStationId: String? = null,
)

data class ProviderRouteIds(
    val tagoRouteId: String? = null,
    val seoulBusRouteId: String? = null,
    val gbisRouteId: String? = null,
)

data class BusApproachPositions(
    val provider: BusDataProvider,
    val city: TransitCity,
    val routeNumber: RouteNumber,
    val stop: TransitStopRef,
    val providerRouteId: String,
    val targetStopOrder: Int,
    val vehicles: List<ApproachingBus>,
    val fetchedAtMillis: Long,
) {
    init {
        require(providerRouteId.isNotBlank()) { "providerRouteId must not be blank." }
        require(targetStopOrder > 0) { "targetStopOrder must be greater than 0." }
    }
}

data class ApproachingBus(
    val vehicleId: String?,
    val plateNumber: String?,
    val currentStopId: String,
    val currentStopName: String?,
    val currentStopOrder: Int,
    val stopsAway: Int,
    val latitude: Double?,
    val longitude: Double?,
    val routeType: String?,
    val arrivalMessage: String? = null,
    val estimatedArrivalSeconds: Int? = null,
    val viaTurnaround: Boolean = false,
    // Zero means full. A missing reading must not be shown as zero.
    val remainingSeats: Int? = null,
) {
    init {
        require(currentStopId.isNotBlank()) { "currentStopId must not be blank." }
        require(currentStopOrder > 0) { "currentStopOrder must be greater than 0." }
        require(stopsAway >= 0) { "stopsAway must not be negative." }
    }
}

internal fun remainingStopsOnRoute(currentStopOrder: Int, targetStopOrder: Int, routeStopCount: Int): Int? =
    when {
        currentStopOrder <= targetStopOrder -> targetStopOrder - currentStopOrder
        currentStopOrder <= routeStopCount -> (routeStopCount - currentStopOrder) + targetStopOrder
        else -> null
    }

enum class BusDataProvider {
    TAGO,
    SEOUL,
    GBIS,
}

data class TransitRouteType(
    val provider: BusDataProvider,
    val code: String,
    val name: String? = null,
) {
    init {
        require(code.isNotBlank()) { "route type code must not be blank." }
    }
}

class BusStopDataException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    sealed interface Reason {
        data class MissingProviderId(
            val provider: BusDataProvider,
            val fieldName: String,
        ) : Reason

        data class RouteNotFound(
            val provider: BusDataProvider,
            val routeNumber: String,
        ) : Reason

        data class AmbiguousRoute(
            val provider: BusDataProvider,
            val routeNumber: String,
            val candidateRouteIds: List<String>,
        ) : Reason

        data class StopNotOnRoute(
            val provider: BusDataProvider,
            val stopId: String,
            val routeId: String,
        ) : Reason

        data class ApiRejected(
            val provider: BusDataProvider,
            val code: String,
            val providerMessage: String,
        ) : Reason

        data class Network(
            val provider: BusDataProvider,
        ) : Reason

        data class Parse(
            val provider: BusDataProvider,
        ) : Reason
    }
}

interface BusApproachResolver {
    suspend fun resolve(query: BusApproachQuery): ProviderBusApproachQuery
}

sealed interface ProviderBusApproachQuery {
    val routeNumber: RouteNumber
    val maxVehicles: Int

    data class Tago(
        val cityCode: String,
        val nodeId: String,
        override val routeNumber: RouteNumber,
        override val maxVehicles: Int,
    ) : ProviderBusApproachQuery

    data class Seoul(
        val arsId: String?,
        val stationId: String?,
        val busRouteId: String?,
        override val routeNumber: RouteNumber,
        override val maxVehicles: Int,
    ) : ProviderBusApproachQuery

    data class Gbis(
        val stationId: String,
        val areaId: String?,
        override val routeNumber: RouteNumber,
        override val maxVehicles: Int,
    ) : ProviderBusApproachQuery
}
