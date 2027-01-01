package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import java.io.IOException
import kotlinx.serialization.json.JsonObject

class GbisBusStopDataStore(
    private val serviceKey: String,
    private val httpClient: HttpClient = createDefaultHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : BusStopDataStore {
    init {
        require(serviceKey.isNotBlank()) { "serviceKey must not be blank." }
        require(baseUrl.isNotBlank()) { "baseUrl must not be blank." }
    }

    override suspend fun getApproachingBuses(query: BusApproachQuery): BusApproachPositions {
        val resolved = query.toGbisQuery()
        val routeId = query.providerRouteIds.gbisRouteId?.takeIf(String::isNotBlank)
            ?: findRoute(resolved.routeNumber).routeId
        val routeStops = fetchRouteStops(routeId)
        val targetStop = findTargetStop(routeStops, routeId, resolved.stationId)
        val routeStopCount = routeStops.maxOfOrNull { it.stationOrder } ?: targetStop.stationOrder
        val vehicles = fetchBusLocations(routeId)
            .asSequence()
            .map { location ->
                location.toApproachingBus(
                    targetStopOrder = targetStop.stationOrder,
                    routeStopCount = routeStopCount,
                )
            }
            .filterNotNull()
            .sortedBy { it.stopsAway }
            .take(resolved.maxVehicles.coerceIn(1, BusApproachQuery.MAX_SUPPORTED_VEHICLES))
            .toList()

        return BusApproachPositions(
            provider = PROVIDER,
            city = query.city,
            routeNumber = query.routeNumber,
            stop = query.stop.copy(
                displayName = query.stop.displayName ?: targetStop.stationName,
            ),
            providerRouteId = routeId,
            targetStopOrder = targetStop.stationOrder,
            vehicles = vehicles,
            fetchedAtMillis = nowMillis(),
        )
    }

    private fun BusApproachQuery.toGbisQuery(): ProviderBusApproachQuery.Gbis {
        val stationId = stop.providerIds.gbisStationId?.takeIf(String::isNotBlank)
            ?: throw missingProviderId("stop.providerIds.gbisStationId")

        return ProviderBusApproachQuery.Gbis(
            stationId = stationId,
            areaId = city.providerIds.gbisAreaId,
            routeNumber = routeNumber,
            maxVehicles = limitedVehicleCount,
        )
    }

    private suspend fun findRoute(routeNumber: RouteNumber): GbisRoute {
        val routes = requestItems(
            endpoint = "busrouteservice/v2/getBusRouteListv2",
            parameters = mapOf("keyword" to routeNumber.value.withoutLeadingZeroesIfNumeric()),
            itemKey = "busRouteList",
        ).mapNotNull { item ->
            val routeId = item.gbisText("routeId") ?: return@mapNotNull null
            val resolvedRouteNumber = item.gbisText("routeName") ?: return@mapNotNull null

            GbisRoute(
                routeId = routeId,
                routeNumber = resolvedRouteNumber,
            )
        }

        val exactMatches = routes
            .filter { it.routeNumber.trim() == routeNumber.value.trim() }
            .distinctBy { it.routeId }

        return when (exactMatches.size) {
            0 -> throw BusStopDataException(
                reason = BusStopDataException.Reason.RouteNotFound(
                    provider = PROVIDER,
                    routeNumber = routeNumber.value,
                ),
                message = "GBIS route was not found for route number ${routeNumber.value}.",
            )

            1 -> exactMatches.single()

            else -> throw BusStopDataException(
                reason = BusStopDataException.Reason.AmbiguousRoute(
                    provider = PROVIDER,
                    routeNumber = routeNumber.value,
                    candidateRouteIds = exactMatches.map { it.routeId },
                ),
                message = "GBIS returned multiple exact matches for route number ${routeNumber.value}.",
            )
        }
    }

    private suspend fun fetchRouteStops(routeId: String): List<GbisRouteStop> =
        requestItems(
            endpoint = "busrouteservice/v2/getBusRouteStationListv2",
            parameters = mapOf("routeId" to routeId),
            itemKey = "busRouteStationList",
        ).mapNotNull { item ->
            val stationId = item.gbisText("stationId") ?: return@mapNotNull null
            val stationOrder = item.int("stationSeq")
                ?: item.int("stationOrder")
                ?: item.int("stationNo")
                ?: return@mapNotNull null

            GbisRouteStop(
                stationId = stationId,
                stationName = item.gbisText("stationName") ?: item.gbisText("stationNm"),
                stationOrder = stationOrder,
            )
        }

    private fun findTargetStop(
        stops: List<GbisRouteStop>,
        routeId: String,
        stationId: String,
    ): GbisRouteStop {
        return stops.firstOrNull { it.stationId == stationId }
            ?: throw BusStopDataException(
                reason = BusStopDataException.Reason.StopNotOnRoute(
                    provider = PROVIDER,
                    stopId = stationId,
                    routeId = routeId,
                ),
                message = "GBIS stop $stationId is not on route $routeId.",
            )
    }

    internal suspend fun routePositions(routeId: String): List<RouteBusPosition> =
        fetchBusLocations(routeId).map {
            RouteBusPosition(
                order = it.stationOrder,
                vehicleId = it.vehicleId ?: it.plateNumber,
                stopId = it.stationId,
                vehicleLocation = geoCoordinateOrNull(it.latitude, it.longitude),
                remainingSeats = it.remainingSeats,
            )
        }

    private suspend fun fetchBusLocations(routeId: String): List<GbisBusLocation> =
        requestItems(
            endpoint = "buslocationservice/v2/getBusLocationListv2",
            parameters = mapOf("routeId" to routeId),
            itemKey = "busLocationList",
        ).mapNotNull { item ->
            val stationId = item.gbisText("stationId") ?: return@mapNotNull null
            val stationOrder = item.int("stationSeq")
                ?: item.int("stationOrder")
                ?: item.int("stationNo")
                ?: return@mapNotNull null

            GbisBusLocation(
                stationId = stationId,
                stationName = item.gbisText("stationName") ?: item.gbisText("stationNm"),
                stationOrder = stationOrder,
                vehicleId = item.gbisText("vehId") ?: item.gbisText("vehicleId"),
                plateNumber = item.gbisText("plateNo") ?: item.gbisText("plateNum"),
                latitude = item.double("gpsY") ?: item.double("y"),
                longitude = item.double("gpsX") ?: item.double("x"),
                remainingSeats = item.int("remainSeatCnt")?.takeIf { it >= 0 },
            )
        }

    private suspend fun requestItems(
        endpoint: String,
        parameters: Map<String, String>,
        itemKey: String,
    ): List<JsonObject> = parseGbisItems(request(endpoint, parameters), itemKey)

    private suspend fun request(
        endpoint: String,
        parameters: Map<String, String>,
    ): String {
        val url = "${baseUrl.trimEnd('/')}/${endpoint.trimStart('/')}"

        return try {
            httpClient.get(url) {
                parameter("serviceKey", serviceKey)
                parameter("format", "json")
                parameters.forEach { (key, value) ->
                    parameter(key, value)
                }
            }.bodyAsText()
        } catch (exception: IOException) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.Network(PROVIDER),
                message = "GBIS network request failed.",
                cause = exception,
            )
        }
    }

    private fun missingProviderId(fieldName: String): BusStopDataException =
        BusStopDataException(
            reason = BusStopDataException.Reason.MissingProviderId(
                provider = PROVIDER,
                fieldName = fieldName,
            ),
            message = "GBIS requires $fieldName.",
        )

    private fun GbisBusLocation.toApproachingBus(
        targetStopOrder: Int,
        routeStopCount: Int,
    ): ApproachingBus? {
        val stopsAway = remainingStopsOnRoute(stationOrder, targetStopOrder, routeStopCount) ?: return null

        return ApproachingBus(
            vehicleId = vehicleId,
            plateNumber = plateNumber,
            currentStopId = stationId,
            currentStopName = stationName,
            currentStopOrder = stationOrder,
            stopsAway = stopsAway,
            latitude = latitude,
            longitude = longitude,
            routeType = null,
            viaTurnaround = stationOrder > targetStopOrder,
            remainingSeats = remainingSeats,
        )
    }

    private fun JsonObject.int(key: String): Int? =
        gbisText(key)?.toIntOrNull()

    private fun JsonObject.double(key: String): Double? =
        gbisText(key)?.toDoubleOrNull()

    private data class GbisRoute(
        val routeId: String,
        val routeNumber: String,
    )

    private data class GbisRouteStop(
        val stationId: String,
        val stationName: String?,
        val stationOrder: Int,
    )

    private data class GbisBusLocation(
        val stationId: String,
        val stationName: String?,
        val stationOrder: Int,
        val vehicleId: String?,
        val plateNumber: String?,
        val latitude: Double?,
        val longitude: Double?,
        val remainingSeats: Int?,
    )

    companion object {
        private val PROVIDER = BusDataProvider.GBIS
        private const val DEFAULT_BASE_URL = "https://apis.data.go.kr/6410000"

        private fun createDefaultHttpClient(): HttpClient =
            HttpClient(OkHttp) {
                expectSuccess = false
            }
    }
}
