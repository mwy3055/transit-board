package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import org.w3c.dom.Element

class SeoulBusStopDataStore(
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
        val resolved = query.toSeoulQuery()
        val arsId = resolved.arsId
            ?: throw missingProviderId("stop.providerIds.seoulArsId")
        val busRouteId = resolved.busRouteId
            ?: throw missingProviderId("providerRouteIds.seoulBusRouteId")
        val arrivals = fetchArrivals(busRouteId)
        val arrival = findArrivalForStop(arrivals, busRouteId, arsId)
        val targetStopOrder = arrival.int("staOrd") ?: 1
        val routeStopCount = arrivals.maxOfOrNull { it.int("staOrd") ?: 0 }
            ?.takeIf { it > 0 }
            ?: targetStopOrder
        val maxVehicles = resolved.maxVehicles.coerceIn(1, BusApproachQuery.MAX_SUPPORTED_VEHICLES)
        val approachingBuses = arrival.toApproachingBuses(targetStopOrder)
        val vehicles = if (approachingBuses.size >= maxVehicles) {
            approachingBuses
        } else {
            (approachingBuses + arrivals.toTurnaroundApproachingBuses(targetStopOrder, routeStopCount))
                .distinctBy { it.uniqueVehicleKey() }
                .sortedBy { it.stopsAway }
        }

        return BusApproachPositions(
            provider = PROVIDER,
            city = query.city,
            routeNumber = query.routeNumber,
            stop = query.stop.copy(
                displayName = query.stop.displayName ?: arrival.text("stNm"),
                providerIds = query.stop.providerIds.copy(
                    seoulStationId = query.stop.providerIds.seoulStationId ?: arrival.text("stId"),
                ),
            ),
            providerRouteId = busRouteId,
            targetStopOrder = targetStopOrder,
            vehicles = vehicles.take(maxVehicles),
            fetchedAtMillis = nowMillis(),
        )
    }

    private fun BusApproachQuery.toSeoulQuery(): ProviderBusApproachQuery.Seoul {
        if (!city.providerIds.isSeoul) {
            throw missingProviderId("city.providerIds.isSeoul")
        }

        val arsId = stop.providerIds.seoulArsId?.takeIf(String::isNotBlank)
            ?: throw missingProviderId("stop.providerIds.seoulArsId")

        return ProviderBusApproachQuery.Seoul(
            arsId = arsId,
            stationId = stop.providerIds.seoulStationId,
            busRouteId = providerRouteIds.seoulBusRouteId?.takeIf(String::isNotBlank),
            routeNumber = routeNumber,
            maxVehicles = limitedVehicleCount,
        )
    }

    private suspend fun fetchArrivals(busRouteId: String): List<Element> =
        requestItems(
            endpoint = "arrive/getArrInfoByRouteAll",
            parameters = mapOf("busRouteId" to busRouteId),
        )

    private fun findArrivalForStop(
        items: List<Element>,
        busRouteId: String,
        arsId: String,
    ): Element {
        return items.firstOrNull { it.text("arsId") == arsId }
            ?: throw BusStopDataException(
                reason = BusStopDataException.Reason.StopNotOnRoute(
                    provider = PROVIDER,
                    stopId = arsId,
                    routeId = busRouteId,
                ),
                message = "Seoul stop $arsId is not on route $busRouteId.",
            )
    }

    private suspend fun requestItems(
        endpoint: String,
        parameters: Map<String, String>,
    ): List<Element> {
        val document = parseDocument(request(endpoint, parameters))
        val headerCode = document.documentElement.text("headerCd")
            ?: throw parseFailure("Seoul response does not contain headerCd.")
        val headerMessage = document.documentElement.text("headerMsg") ?: ""

        if (headerCode != SUCCESS_CODE) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.ApiRejected(
                    provider = PROVIDER,
                    code = headerCode,
                    providerMessage = headerMessage,
                ),
                message = "Seoul rejected the request: $headerCode $headerMessage",
            )
        }

        val nodes = document.getElementsByTagName("itemList")
        return List(nodes.length) { index -> nodes.item(index) }
            .filterIsInstance<Element>()
    }

    private suspend fun request(
        endpoint: String,
        parameters: Map<String, String>,
    ): String {
        val url = "${baseUrl.trimEnd('/')}/$endpoint"

        return try {
            httpClient.get(url) {
                parameter("serviceKey", serviceKey)
                parameters.forEach { (key, value) ->
                    parameter(key, value)
                }
            }.bodyAsText()
        } catch (exception: IOException) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.Network(PROVIDER),
                message = "Seoul network request failed.",
                cause = exception,
            )
        }
    }

    private fun parseDocument(xml: String) =
        try {
            DocumentBuilderFactory.newInstance()
                .apply {
                    isNamespaceAware = false
                    setFeatureIfSupported("http://apache.org/xml/features/disallow-doctype-decl", true)
                    setFeatureIfSupported("http://xml.org/sax/features/external-general-entities", false)
                    setFeatureIfSupported("http://xml.org/sax/features/external-parameter-entities", false)
                }
                .newDocumentBuilder()
                .parse(xml.byteInputStream())
        } catch (exception: Exception) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.Parse(PROVIDER),
                message = "Seoul response could not be parsed.",
                cause = exception,
            )
        }

    private fun DocumentBuilderFactory.setFeatureIfSupported(
        name: String,
        value: Boolean,
    ) {
        try {
            setFeature(name, value)
        } catch (_: ParserConfigurationException) {
            // Android's XML parser support differs by API level. Keep parsing,
            // while still applying the hardening flags that are available.
        }
    }

    private fun Element.toApproachingBuses(targetStopOrder: Int): List<ApproachingBus> =
        listOfNotNull(
            toApproachingBus(index = 1, targetStopOrder = targetStopOrder),
            toApproachingBus(index = 2, targetStopOrder = targetStopOrder),
        )

    private fun Element.toApproachingBus(
        index: Int,
        targetStopOrder: Int,
    ): ApproachingBus? {
        val arrivalMessage = text("arrmsg$index")?.takeIf(String::isNotBlank)
            ?: return null
        if (arrivalMessage in NO_ARRIVAL_MESSAGES) {
            return null
        }
        val estimatedArrivalSeconds = int("exps$index")?.takeIf { it > 0 }
        val vehicleId = text("vehId$index")?.takeUnless { it == "0" }
        val currentStopOrder = int("sectOrd$index")
            ?.takeIf { it > 0 }
            ?: targetStopOrder
        if (currentStopOrder > targetStopOrder) {
            return null
        }
        val stopsAway = (targetStopOrder - currentStopOrder).coerceAtLeast(0)

        return ApproachingBus(
            vehicleId = vehicleId,
            plateNumber = null,
            currentStopId = text("stId") ?: text("arsId") ?: "unknown",
            currentStopName = text("stationNm$index"),
            currentStopOrder = currentStopOrder,
            stopsAway = stopsAway,
            latitude = null,
            longitude = null,
            routeType = text("routeType"),
            arrivalMessage = arrivalMessage,
            estimatedArrivalSeconds = estimatedArrivalSeconds,
        )
    }

    private fun List<Element>.toTurnaroundApproachingBuses(
        targetStopOrder: Int,
        routeStopCount: Int,
    ): List<ApproachingBus> =
        asSequence()
            .flatMap { item ->
                sequenceOf(1, 2).mapNotNull { index ->
                    item.toTurnaroundApproachingBus(
                        index = index,
                        targetStopOrder = targetStopOrder,
                        routeStopCount = routeStopCount,
                    )
                }
            }
            .distinctBy { it.uniqueVehicleKey() }
            .sortedBy { it.stopsAway }
            .toList()

    private fun Element.toTurnaroundApproachingBus(
        index: Int,
        targetStopOrder: Int,
        routeStopCount: Int,
    ): ApproachingBus? {
        val currentStopOrder = int("sectOrd$index")
            ?.takeIf { it > targetStopOrder && it <= routeStopCount }
            ?: return null
        val stationName = text("stationNm$index")
        val vehicleId = text("vehId$index")?.takeUnless { it == "0" }
        if (vehicleId == null && stationName == null) {
            return null
        }

        return ApproachingBus(
            vehicleId = vehicleId,
            plateNumber = null,
            currentStopId = "seoul-order-$currentStopOrder",
            currentStopName = stationName,
            currentStopOrder = currentStopOrder,
            stopsAway = (routeStopCount - currentStopOrder) + targetStopOrder,
            latitude = null,
            longitude = null,
            routeType = text("routeType"),
            viaTurnaround = true,
        )
    }

    private fun ApproachingBus.uniqueVehicleKey(): String =
        vehicleId
            ?.takeIf(String::isNotBlank)
            ?.let { "vehicle:$it" }
            ?: "position:$currentStopOrder:${currentStopName.orEmpty()}"

    private fun Element.text(tagName: String): String? =
        getElementsByTagName(tagName)
            .item(0)
            ?.textContent
            ?.trim()
            ?.takeIf(String::isNotBlank)

    private fun Element.int(tagName: String): Int? =
        text(tagName)?.toIntOrNull()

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
            message = "Seoul requires $fieldName.",
        )

    companion object {
        private val PROVIDER = BusDataProvider.SEOUL
        private val NO_ARRIVAL_MESSAGES = setOf("없음", "출발대기")
        private const val SUCCESS_CODE = "0"
        private const val DEFAULT_BASE_URL = "http://ws.bus.go.kr/api/rest"

        private fun createDefaultHttpClient(): HttpClient =
            HttpClient(OkHttp) {
                expectSuccess = false
            }
    }
}
