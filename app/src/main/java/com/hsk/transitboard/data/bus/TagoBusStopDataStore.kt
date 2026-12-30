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

class TagoBusStopDataStore(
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
        val resolved = query.toTagoQuery()
        val route = findRoute(resolved.cityCode, resolved.routeNumber)
        val routeStops = fetchRouteStops(resolved.cityCode, route.routeId)
        val targetStop = findTargetStop(routeStops, route.routeId, resolved.nodeId)
        val routeStopCount = routeStops.maxOfOrNull { it.nodeOrder } ?: targetStop.nodeOrder
        val vehicles = fetchBusLocations(resolved.cityCode, route.routeId)
            .asSequence()
            .map { location ->
                location.toApproachingBus(
                    targetStopOrder = targetStop.nodeOrder,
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
            stop = query.stop,
            providerRouteId = route.routeId,
            targetStopOrder = targetStop.nodeOrder,
            vehicles = vehicles,
            fetchedAtMillis = nowMillis(),
        )
    }

    private fun BusApproachQuery.toTagoQuery(): ProviderBusApproachQuery.Tago {
        val cityCode = city.providerIds.tagoCityCode?.takeIf(String::isNotBlank)
            ?: throw missingProviderId("city.providerIds.tagoCityCode")
        val nodeId = stop.providerIds.tagoNodeId?.takeIf(String::isNotBlank)
            ?: throw missingProviderId("stop.providerIds.tagoNodeId")

        return ProviderBusApproachQuery.Tago(
            cityCode = cityCode,
            nodeId = nodeId,
            routeNumber = routeNumber,
            maxVehicles = limitedVehicleCount,
        )
    }

    private suspend fun findRoute(cityCode: String, routeNumber: RouteNumber): TagoRoute {
        val routes = requestItems(
            endpoint = "BusRouteInfoInqireService/getRouteNoList",
            parameters = mapOf(
                "cityCode" to cityCode,
                "routeNo" to routeNumber.value,
                "numOfRows" to ROUTE_SEARCH_ROWS,
                "pageNo" to "1",
            ),
        ).mapNotNull { item ->
            val routeId = item.text("routeid") ?: return@mapNotNull null
            val resolvedRouteNumber = item.text("routeno") ?: return@mapNotNull null

            TagoRoute(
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
                message = "TAGO route was not found for route number ${routeNumber.value}.",
            )

            1 -> exactMatches.single()

            else -> throw BusStopDataException(
                reason = BusStopDataException.Reason.AmbiguousRoute(
                    provider = PROVIDER,
                    routeNumber = routeNumber.value,
                    candidateRouteIds = exactMatches.map { it.routeId },
                ),
                message = "TAGO returned multiple exact matches for route number ${routeNumber.value}.",
            )
        }
    }

    private suspend fun fetchRouteStops(
        cityCode: String,
        routeId: String,
    ): List<TagoRouteStop> =
        requestItems(
            endpoint = "BusRouteInfoInqireService/getRouteAcctoThrghSttnList",
            parameters = mapOf(
                "cityCode" to cityCode,
                "routeId" to routeId,
                "numOfRows" to ROUTE_STOP_ROWS,
                "pageNo" to "1",
            ),
        ).mapNotNull { item ->
            val stopNodeId = item.text("nodeid") ?: return@mapNotNull null
            val nodeOrder = item.int("nodeord") ?: return@mapNotNull null

            TagoRouteStop(
                nodeId = stopNodeId,
                nodeName = item.text("nodenm"),
                nodeOrder = nodeOrder,
            )
        }

    private fun findTargetStop(
        stops: List<TagoRouteStop>,
        routeId: String,
        nodeId: String,
    ): TagoRouteStop {
        return stops.firstOrNull { it.nodeId == nodeId }
            ?: throw BusStopDataException(
                reason = BusStopDataException.Reason.StopNotOnRoute(
                    provider = PROVIDER,
                    stopId = nodeId,
                    routeId = routeId,
                ),
                message = "TAGO stop $nodeId is not on route $routeId.",
            )
    }

    internal suspend fun routePositions(cityCode: String, routeId: String): List<RouteBusPosition> =
        fetchBusLocations(cityCode, routeId).map {
            RouteBusPosition(
                order = it.nodeOrder,
                vehicleId = it.vehicleNumber,
                stopId = it.nodeId,
                vehicleLocation = geoCoordinateOrNull(it.latitude, it.longitude),
            )
        }

    private suspend fun fetchBusLocations(
        cityCode: String,
        routeId: String,
    ): List<TagoBusLocation> =
        requestItems(
            endpoint = "BusLcInfoInqireService/getRouteAcctoBusLcList",
            parameters = mapOf(
                "cityCode" to cityCode,
                "routeId" to routeId,
                "numOfRows" to BUS_LOCATION_ROWS,
                "pageNo" to "1",
            ),
        ).mapNotNull { item ->
            val nodeId = item.text("nodeid") ?: return@mapNotNull null
            val nodeOrder = item.int("nodeord") ?: return@mapNotNull null

            TagoBusLocation(
                nodeId = nodeId,
                nodeName = item.text("nodenm"),
                nodeOrder = nodeOrder,
                routeName = item.text("routenm"),
                routeType = item.text("routetp"),
                vehicleNumber = item.text("vehicleno"),
                latitude = item.double("gpslati"),
                longitude = item.double("gpslong"),
            )
        }

    private suspend fun requestItems(
        endpoint: String,
        parameters: Map<String, String>,
    ): List<JsonObject> {
        val responseText = request(endpoint, parameters)
        val root = parseResponse(responseText)
        val response = root.objectOrNull("response")
            ?: throw parseFailure("TAGO response does not contain response.")
        val header = response.objectOrNull("header")
            ?: throw parseFailure("TAGO response does not contain header.")
        val resultCode = header.text("resultCode")
            ?: throw parseFailure("TAGO response does not contain resultCode.")
        val resultMessage = header.text("resultMsg") ?: header.text("resultMessage") ?: ""

        if (resultCode != SUCCESS_CODE) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.ApiRejected(
                    provider = PROVIDER,
                    code = resultCode,
                    providerMessage = resultMessage,
                ),
                message = "TAGO rejected the request: $resultCode $resultMessage",
            )
        }

        val body = response.objectOrNull("body") ?: return emptyList()
        val items = body["items"] ?: return emptyList()
        val item = (items as? JsonObject)?.get("item") ?: return emptyList()

        return item.objectList()
    }

    private suspend fun request(
        endpoint: String,
        parameters: Map<String, String>,
    ): String {
        val url = "${baseUrl.trimEnd('/')}/$endpoint"

        return try {
            httpClient.get(url) {
                parameter("serviceKey", serviceKey)
                parameter("_type", "json")
                parameters.forEach { (key, value) ->
                    parameter(key, value)
                }
            }.bodyAsText()
        } catch (exception: IOException) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.Network(PROVIDER),
                message = "TAGO network request failed.",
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
                message = "TAGO response was not a JSON object.",
                cause = exception,
            )
        } catch (exception: SerializationException) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.Parse(PROVIDER),
                message = "TAGO response could not be parsed.",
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
            message = "TAGO requires $fieldName.",
        )

    private fun TagoBusLocation.toApproachingBus(
        targetStopOrder: Int,
        routeStopCount: Int,
    ): ApproachingBus? {
        val stopsAway = remainingStopsOnRoute(nodeOrder, targetStopOrder, routeStopCount) ?: return null

        return ApproachingBus(
            vehicleId = vehicleNumber,
            plateNumber = vehicleNumber,
            currentStopId = nodeId,
            currentStopName = nodeName,
            currentStopOrder = nodeOrder,
            stopsAway = stopsAway,
            latitude = latitude,
            longitude = longitude,
            routeType = routeType,
            viaTurnaround = nodeOrder > targetStopOrder,
        )
    }

    private fun JsonObject.objectOrNull(key: String): JsonObject? =
        this[key] as? JsonObject

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.jsonPrimitive
            ?.contentOrNull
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

    private data class TagoRoute(
        val routeId: String,
        val routeNumber: String,
    )

    private data class TagoRouteStop(
        val nodeId: String,
        val nodeName: String?,
        val nodeOrder: Int,
    )

    private data class TagoBusLocation(
        val nodeId: String,
        val nodeName: String?,
        val nodeOrder: Int,
        val routeName: String?,
        val routeType: String?,
        val vehicleNumber: String?,
        val latitude: Double?,
        val longitude: Double?,
    )

    companion object {
        private val PROVIDER = BusDataProvider.TAGO
        private const val SUCCESS_CODE = "00"
        private const val ROUTE_SEARCH_ROWS = "100"
        private const val ROUTE_STOP_ROWS = "500"
        private const val BUS_LOCATION_ROWS = "100"
        private const val DEFAULT_BASE_URL = "https://apis.data.go.kr/1613000"

        private fun createDefaultHttpClient(): HttpClient =
            HttpClient(OkHttp) {
                expectSuccess = false
            }
    }
}
