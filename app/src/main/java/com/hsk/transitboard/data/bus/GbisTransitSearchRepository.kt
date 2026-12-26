package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import java.io.IOException
import kotlinx.serialization.json.JsonObject

class GbisTransitSearchRepository(
    private val serviceKey: String,
    private val httpClient: HttpClient = createDefaultHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL,
) : TransitSearchRepository {
    init {
        require(serviceKey.isNotBlank()) { "serviceKey must not be blank." }
        require(baseUrl.isNotBlank()) { "baseUrl must not be blank." }
    }

    override suspend fun search(input: String): TransitSearchResults {
        val query = input.trim()
        if (query.isBlank()) {
            return TransitSearchResults.Empty
        }

        return TransitSearchResults(
            routes = requestItems(
                endpoint = "getBusRouteListv2",
                parameters = mapOf("keyword" to query.withoutLeadingZeroesIfNumeric()),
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
            .inRouteOrder()
    }

    private val positionSource by lazy {
        GbisBusStopDataStore(serviceKey, httpClient, baseUrl.trimEnd('/').removeSuffix("/busrouteservice/v2"))
    }

    override suspend fun getRoutePositions(route: TransitRouteCandidate): List<RouteBusPosition>? {
        val routeId = route.route.providerIds.gbisRouteId?.takeIf(String::isNotBlank) ?: return null
        return positionSource.routePositions(routeId)
    }

    override suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate> =
        emptyList()

    private suspend fun requestItems(
        endpoint: String,
        parameters: Map<String, String>,
        itemKey: String,
    ): List<JsonObject> = parseGbisItems(request(endpoint, parameters), itemKey)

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
        val routeId = gbisText("routeId") ?: return null
        val routeNumber = gbisText("routeName") ?: return null
        val start = gbisText("startStationName")
        val end = gbisText("endStationName")
        val routeTypeCode = gbisText("routeTypeCd")
        val routeTypeName = gbisText("routeTypeName")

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
        val stationId = gbisText("stationId") ?: return null
        val mobileNo = gbisText("mobileNo")
            ?.takeUnless { it == "0" }
        return TransitStopCandidate(
            city = toTransitCity(fallbackCity),
            routeOrder = (gbisText("stationSeq") ?: gbisText("stationOrder"))?.toIntOrNull(),
            isTurnaround = gbisText("turnYn") == "Y",
            stop = TransitStopRef(
                displayId = mobileNo ?: stationId,
                displayName = gbisText("stationName"),
                providerIds = ProviderStopIds(gbisStationId = stationId),
            ),
            stopLocation = geoCoordinateOrNull(
                latitude = gbisText("y")?.toDoubleOrNull(),
                longitude = gbisText("x")?.toDoubleOrNull(),
            ),
        )
    }

    private fun JsonObject.toTransitCity(fallback: TransitCity? = null): TransitCity {
        val displayName = gbisText("regionName")
            ?: gbisText("adminName")
            ?: fallback?.displayName
            ?: GYEONGGI_DISPLAY_NAME
        val districtCode = gbisText("districtCd")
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

    private fun String?.hasText(): Boolean =
        !isNullOrBlank()

    companion object {
        private val PROVIDER = BusDataProvider.GBIS
        private const val GYEONGGI_DISPLAY_NAME = "\uACBD\uAE30"
        private const val GYEONGGI_DISTRICT_CODE = "2"
        private const val DEFAULT_BASE_URL = "https://apis.data.go.kr/6410000/busrouteservice/v2"

        private fun createDefaultHttpClient(): HttpClient =
            HttpClient(OkHttp) {
                expectSuccess = false
            }
    }
}
