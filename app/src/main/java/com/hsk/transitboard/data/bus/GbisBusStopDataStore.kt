package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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

    private val json = Json {
        ignoreUnknownKeys = true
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
            parameters = mapOf("keyword" to routeNumber.value.normalizedRouteQuery()),
            itemKey = "busRouteList",
        ).mapNotNull { item ->
            val routeId = item.text("routeId") ?: return@mapNotNull null
            val resolvedRouteNumber = item.text("routeName") ?: return@mapNotNull null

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
            val stationId = item.text("stationId") ?: return@mapNotNull null
            val stationOrder = item.int("stationSeq")
                ?: item.int("stationOrder")
                ?: item.int("stationNo")
                ?: return@mapNotNull null

            GbisRouteStop(
                stationId = stationId,
                stationName = item.text("stationName") ?: item.text("stationNm"),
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

    private suspend fun fetchBusLocations(routeId: String): List<GbisBusLocation> =
        requestItems(
            endpoint = "buslocationservice/v2/getBusLocationListv2",
            parameters = mapOf("routeId" to routeId),
            itemKey = "busLocationList",
        ).mapNotNull { item ->
            val stationId = item.text("stationId") ?: return@mapNotNull null
            val stationOrder = item.int("stationSeq")
                ?: item.int("stationOrder")
                ?: item.int("stationNo")
                ?: return@mapNotNull null

            GbisBusLocation(
                stationId = stationId,
                stationName = item.text("stationName") ?: item.text("stationNm"),
                stationOrder = stationOrder,
                vehicleId = item.text("vehId") ?: item.text("vehicleId"),
                plateNumber = item.text("plateNo") ?: item.text("plateNum"),
                latitude = item.double("gpsY") ?: item.double("y"),
                longitude = item.double("gpsX") ?: item.double("x"),
            )
        }

    private suspend fun requestItems(
        endpoint: String,
        parameters: Map<String, String>,
        itemKey: String,
    ): List<JsonObject> {
        val responseText = request(endpoint, parameters)
        val root = parseResponse(responseText)
        val response = root.objectOrNull("response") ?: root
        val header = response.objectOrNull("msgHeader")
            ?: throw parseFailure("GBIS response does not contain msgHeader.")
        val resultCode = header.text("resultCode")
            ?: throw parseFailure("GBIS response does not contain resultCode.")
        val resultMessage = header.text("resultMessage") ?: ""

        if (resultCode == NO_RESULT_CODE) {
            return emptyList()
        }

        if (resultCode != SUCCESS_CODE) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.ApiRejected(
                    provider = PROVIDER,
                    code = resultCode,
                    providerMessage = resultMessage,
                ),
                message = "GBIS rejected the request: $resultCode $resultMessage",
            )
        }

        val body = response.objectOrNull("msgBody") ?: return emptyList()
        return body[itemKey]?.objectList().orEmpty()
    }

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

    private fun parseResponse(responseText: String): JsonObject =
        try {
            json.parseToJsonElement(responseText).jsonObject
        } catch (exception: IllegalArgumentException) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.Parse(PROVIDER),
                message = "GBIS response was not a JSON object.",
                cause = exception,
            )
        } catch (exception: SerializationException) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.Parse(PROVIDER),
                message = "GBIS response could not be parsed.",
                cause = exception,
            )
        }

    private fun parseFailure(message: String): BusStopDataException =
        BusStopDataException(
            reason = BusStopDataException.Reason.Parse(PROVIDER),
            message = message,
        )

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
        val viaTurnaround = stationOrder > targetStopOrder
        val stopsAway = when {
            stationOrder <= targetStopOrder -> targetStopOrder - stationOrder
            stationOrder <= routeStopCount -> (routeStopCount - stationOrder) + targetStopOrder
            else -> return null
        }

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
            viaTurnaround = viaTurnaround,
        )
    }

    private fun JsonObject.objectOrNull(key: String): JsonObject? =
        this[key] as? JsonObject

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.jsonPrimitive
            ?.contentOrNull
            ?.trim()
            ?.takeIf(String::isNotBlank)

    private fun JsonObject.int(key: String): Int? =
        text(key)?.toIntOrNull()

    private fun JsonObject.double(key: String): Double? =
        text(key)?.toDoubleOrNull()

    private fun JsonElement.objectList(): List<JsonObject> =
        when (this) {
            is JsonArray -> mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(this)
            else -> emptyList()
        }

    private fun String.normalizedRouteQuery(): String =
        if (all(Char::isDigit)) {
            trimStart('0').ifBlank { this }
        } else {
            this
        }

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
    )

    companion object {
        private val PROVIDER = BusDataProvider.GBIS
        private const val SUCCESS_CODE = "0"
        private const val NO_RESULT_CODE = "4"
        private const val DEFAULT_BASE_URL = "https://apis.data.go.kr/6410000"

        private fun createDefaultHttpClient(): HttpClient =
            HttpClient(OkHttp) {
                expectSuccess = false
            }
    }
}
