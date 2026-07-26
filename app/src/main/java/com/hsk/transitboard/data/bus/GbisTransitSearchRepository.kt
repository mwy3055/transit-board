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

class GbisTransitSearchRepository(
    private val serviceKey: String,
    private val httpClient: HttpClient = createDefaultHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL,
) : TransitSearchRepository {
    init {
        require(serviceKey.isNotBlank()) { "serviceKey must not be blank." }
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
            routes = requestItems(
                endpoint = "getBusRouteListv2",
                parameters = mapOf("keyword" to query.normalizedRouteQuery()),
                itemKey = "busRouteList",
            ).mapNotNull { item -> item.toRouteCandidate() }
                .distinctBy { it.route.providerIds.gbisRouteId ?: it.route.routeNumber.value },
            stops = emptyList(),
        )
    }

    override suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate> {
        val routeId = route.route.providerIds.gbisRouteId?.takeIf(String::isNotBlank)
            ?: return emptyList()

        return requestItems(
            endpoint = "getBusRouteStationListv2",
            parameters = mapOf("routeId" to routeId),
            itemKey = "busRouteStationList",
        ).mapNotNull { item -> item.toStopCandidate(route.city) }
            .distinctBy { it.stop.providerIds.gbisStationId ?: it.stop.displayId }
    }

    override suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate> =
        emptyList()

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
        val url = "${baseUrl.trimEnd('/')}/$endpoint"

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
                message = "GBIS search network request failed.",
                cause = exception,
            )
        }
    }

    private fun JsonObject.toRouteCandidate(): TransitRouteCandidate? {
        val routeId = text("routeId") ?: return null
        val routeNumber = text("routeName") ?: return null
        val start = text("startStationName")
        val end = text("endStationName")
        val routeTypeCode = text("routeTypeCd")
        val routeTypeName = text("routeTypeName")

        return TransitRouteCandidate(
            city = toTransitCity(),
            route = TransitRouteRef(
                routeNumber = RouteNumber(routeNumber),
                providerIds = ProviderRouteIds(gbisRouteId = routeId),
                routeType = routeTypeCode?.let { code ->
                    TransitRouteType(
                        provider = PROVIDER,
                        code = code,
                        name = routeTypeName,
                    )
                },
            ),
            displayName = buildRouteDisplayName(routeNumber, start, end),
        )
    }

    private fun JsonObject.toStopCandidate(fallbackCity: TransitCity): TransitStopCandidate? {
        val stationId = text("stationId") ?: return null
        val mobileNo = text("mobileNo")
            ?.takeUnless { it == "0" }
        return TransitStopCandidate(
            city = toTransitCity(fallbackCity),
            stop = TransitStopRef(
                displayId = mobileNo ?: stationId,
                displayName = text("stationName"),
                providerIds = ProviderStopIds(gbisStationId = stationId),
            ),
            stopLocation = geoCoordinateOrNull(
                latitude = text("y")?.toDoubleOrNull(),
                longitude = text("x")?.toDoubleOrNull(),
            ),
        )
    }

    private fun JsonObject.toTransitCity(fallback: TransitCity? = null): TransitCity {
        val displayName = text("regionName")
            ?: text("adminName")
            ?: fallback?.displayName
            ?: GYEONGGI_DISPLAY_NAME
        val districtCode = text("districtCd")
            ?: fallback?.providerIds?.gbisAreaId
            ?: GYEONGGI_DISTRICT_CODE

        return TransitCity(
            displayName = displayName,
            normalizedName = displayName.trim().lowercase(),
            providerIds = ProviderCityIds(gbisAreaId = districtCode),
        )
    }

    private fun buildRouteDisplayName(
        routeNumber: String,
        start: String?,
        end: String?,
    ): String =
        if (start.hasText() && end.hasText()) {
            "$routeNumber ($start -> $end)"
        } else {
            "$routeNumber\uBC88"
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

    private fun String.normalizedRouteQuery(): String =
        if (all(Char::isDigit)) {
            trimStart('0').ifBlank { this }
        } else {
            this
        }

    private fun String?.hasText(): Boolean =
        !isNullOrBlank()

    companion object {
        private val PROVIDER = BusDataProvider.GBIS
        private const val SUCCESS_CODE = "0"
        private const val NO_RESULT_CODE = "4"
        private const val GYEONGGI_DISPLAY_NAME = "\uACBD\uAE30"
        private const val GYEONGGI_DISTRICT_CODE = "2"
        private const val DEFAULT_BASE_URL = "https://apis.data.go.kr/6410000/busrouteservice/v2"

        private fun createDefaultHttpClient(): HttpClient =
            HttpClient(OkHttp) {
                expectSuccess = false
            }
    }
}
