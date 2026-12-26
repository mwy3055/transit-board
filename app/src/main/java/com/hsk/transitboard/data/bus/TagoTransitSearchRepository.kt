package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class TagoTransitSearchRepository(
    private val serviceKey: String,
    private val cities: List<TransitCity> = listOf(INCHEON_CITY),
    private val httpClient: HttpClient = createDefaultHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL,
) : TransitSearchRepository {
    init {
        require(serviceKey.isNotBlank()) { "serviceKey must not be blank." }
        require(cities.isNotEmpty()) { "cities must not be empty." }
        require(baseUrl.isNotBlank()) { "baseUrl must not be blank." }
    }

    private val json = Json {
        ignoreUnknownKeys = true
    }

    override suspend fun search(input: String): TransitSearchResults {
        val query = input.trim()
        if (query.isBlank()) {
            return TransitSearchResults.Empty
        }

        return TransitSearchResults(
            routes = cities.flatMap { city ->
                try {
                    searchRoutes(city, query)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
            }.distinctBy { it.route.providerIds.tagoRouteId ?: it.route.routeNumber.value },
            stops = emptyList(),
        )
    }

    override suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate> {
        val cityCode = route.city.providerIds.tagoCityCode?.takeIf(String::isNotBlank)
            ?: return emptyList()
        val routeId = route.route.providerIds.tagoRouteId?.takeIf(String::isNotBlank)
            ?: return emptyList()

        return requestItems(
            endpoint = "BusRouteInfoInqireService/getRouteAcctoThrghSttnList",
            parameters = mapOf(
                "cityCode" to cityCode,
                "routeId" to routeId,
                "numOfRows" to ROUTE_STOP_ROWS,
                "pageNo" to "1",
            ),
        ).mapNotNull { item -> item.toStopCandidate(route.city) }
            .inRouteOrder()
    }

    private val positionSource by lazy { TagoBusStopDataStore(serviceKey, httpClient, baseUrl) }

    override suspend fun getRoutePositions(route: TransitRouteCandidate): List<RouteBusPosition>? {
        val cityCode = route.city.providerIds.tagoCityCode?.takeIf(String::isNotBlank) ?: return null
        val routeId = route.route.providerIds.tagoRouteId?.takeIf(String::isNotBlank) ?: return null
        return positionSource.routePositions(cityCode, routeId)
    }

    override suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate> =
        emptyList()

    private suspend fun searchRoutes(
        city: TransitCity,
        query: String,
    ): List<TransitRouteCandidate> {
        val cityCode = city.providerIds.tagoCityCode?.takeIf(String::isNotBlank)
            ?: return emptyList()

        return requestItems(
            endpoint = "BusRouteInfoInqireService/getRouteNoList",
            parameters = mapOf(
                "cityCode" to cityCode,
                "routeNo" to query.withoutLeadingZeroesIfNumeric(),
                "numOfRows" to ROUTE_SEARCH_ROWS,
                "pageNo" to "1",
            ),
        ).mapNotNull { item -> item.toRouteCandidate(city) }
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
                message = "TAGO search network request failed.",
                cause = exception,
            )
        }
    }

    private fun JsonObject.toRouteCandidate(city: TransitCity): TransitRouteCandidate? {
        val routeId = text("routeid") ?: return null
        val routeNumber = text("routeno") ?: return null
        val routeTypeName = text("routetp")

        return TransitRouteCandidate(
            city = city,
            route = TransitRouteRef(
                routeNumber = RouteNumber(routeNumber),
                providerIds = ProviderRouteIds(tagoRouteId = routeId),
                routeType = routeTypeName?.let { name ->
                    TransitRouteType(
                        provider = PROVIDER,
                        code = name,
                        name = name,
                    )
                },
            ),
            displayName = "$routeNumber\uBC88",
        )
    }

    private fun JsonObject.toStopCandidate(city: TransitCity): TransitStopCandidate? {
        val nodeId = text("nodeid") ?: return null
        return TransitStopCandidate(
            city = city,
            routeOrder = text("nodeord")?.toIntOrNull(),
            stop = TransitStopRef(
                displayId = nodeId,
                displayName = text("nodenm"),
                providerIds = ProviderStopIds(tagoNodeId = nodeId),
            ),
            stopLocation = geoCoordinateOrNull(
                latitude = text("gpslati")?.toDoubleOrNull(),
                longitude = text("gpslong")?.toDoubleOrNull(),
            ),
        )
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

    private fun JsonObject.objectOrNull(key: String): JsonObject? =
        this[key] as? JsonObject

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.jsonPrimitive
            ?.contentOrNull
            ?.trim()
            ?.takeIf(String::isNotBlank)

    private fun JsonElement.objectList(): List<JsonObject> =
        when (this) {
            is JsonArray -> mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(this)
            else -> emptyList()
        }

    companion object {
        private val PROVIDER = BusDataProvider.TAGO
        private const val SUCCESS_CODE = "00"
        private const val ROUTE_SEARCH_ROWS = "100"
        private const val ROUTE_STOP_ROWS = "500"
        private const val DEFAULT_BASE_URL = "https://apis.data.go.kr/1613000"

        val INCHEON_CITY = TransitCity(
            displayName = "\uC778\uCC9C",
            normalizedName = "incheon",
            providerIds = ProviderCityIds(tagoCityCode = "23"),
        )

        private fun createDefaultHttpClient(): HttpClient =
            HttpClient(OkHttp) {
                expectSuccess = false
            }
    }
}
