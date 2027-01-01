package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.w3c.dom.Element

class SeoulTransitSearchRepository(
    private val serviceKey: String,
    private val httpClient: HttpClient = seoulBusClient(),
    private val baseUrl: String = SEOUL_BUS_API,
) : TransitSearchRepository {
    init {
        require(serviceKey.isNotBlank()) { "serviceKey must not be blank." }
        require(baseUrl == SEOUL_BUS_API) { "Unexpected Seoul bus endpoint." }
    }

    override suspend fun search(input: String): TransitSearchResults {
        val query = input.trim()
        if (query.isBlank()) {
            return TransitSearchResults.Empty
        }

        return TransitSearchResults(
            routes = searchRoutes(query),
            stops = searchStops(query),
        )
    }

    override suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate> {
        val busRouteId = route.route.providerIds.seoulBusRouteId?.takeIf(String::isNotBlank)
            ?: return emptyList()

        return requestItems(
            endpoint = "busRouteInfo/getStaionByRoute",
            parameters = mapOf("busRouteId" to busRouteId),
        ).mapNotNull { item -> item.toStopCandidate() }
            .inRouteOrder()
    }

    @Volatile private var useArrivalPositions = false
    @Volatile private var seatLookupDenied = false

    override suspend fun getRoutePositions(route: TransitRouteCandidate): List<RouteBusPosition>? {
        val routeId = route.route.providerIds.seoulBusRouteId?.takeIf(String::isNotBlank) ?: return null
        val params = mapOf("busRouteId" to routeId)
        if (useArrivalPositions) return arrivalPositions(params)
        val items = try {
            requestItems("buspos/getBusPosByRtid", params)
        } catch (failure: BusStopDataException) {
            // Position and arrival feeds require separate subscriptions. Avoid polling
            // a rejected position endpoint again during the same session.
            if ((failure.reason as? BusStopDataException.Reason.ApiRejected)?.code != "7") throw failure
            useArrivalPositions = true
            return arrivalPositions(params)
        }
        val active = items.filterNot { it.text("isrunyn") in listOf("0", "N") }
        val type = route.route.routeType
        val seats = if (
            !seatLookupDenied && type?.provider == PROVIDER &&
            type.code == SEOUL_METROPOLITAN_ROUTE_TYPE && active.any { it.vehicleId() != null }
        ) {
            fetchSeatCounts(params)
        } else {
            emptyMap()
        }
        return active.map { item ->
            val id = item.vehicleId()
            val stopped = when (item.text("stopFlag")) {
                "1" -> true
                "0" -> false
                else -> null
            }
            RouteBusPosition(
                order = item.text("sectOrd")?.toIntOrNull(),
                vehicleId = id ?: item.text("plainNo"),
                sectionId = item.text("sectionId")?.takeUnless { it == "0" },
                stopId = item.text("nextStId")?.takeIf { stopped == false && it != "0" },
                atStop = stopped,
                sectionProgress = item.sectionProgress(),
                vehicleLocation = item.toGeoCoordinate(),
                remainingSeats = id?.let { seats[it] },
            )
        }
    }

    private fun Element.sectionProgress(): Double? {
        val length = text("fullSectDist")?.toDoubleOrNull() ?: return null
        val offset = text("sectDist")?.toDoubleOrNull() ?: return null
        if (!length.isFinite() || length <= 0 || offset !in 0.0..length) return null
        return offset / length
    }

    private fun Element.vehicleId(suffix: String = ""): String? =
        text("vehId$suffix")?.takeUnless { it == "0" }

    // The position feed has no seat counts. A separate arrival subscription
    // is optional and must not prevent the route from showing live positions.
    private suspend fun fetchSeatCounts(params: Map<String, String>): Map<String, Int> =
        try {
            withTimeoutOrNull(2_000) {
                requestItems("arrive/getArrInfoByRouteAll", params).seatsByVehicle()
            }.orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: BusStopDataException) {
            if ((failure.reason as? BusStopDataException.Reason.ApiRejected)?.code == "7") {
                seatLookupDenied = true
            }
            emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }

    private fun List<Element>.seatsByVehicle(): Map<String, Int> = buildMap {
        for (row in this@seatsByVehicle) {
            for (index in 1..2) {
                val id = row.vehicleId(index.toString()) ?: continue
                val count = row.seoulRemainingSeats(index) ?: continue
                if (id !in this) put(id, count)
            }
        }
    }

    private suspend fun arrivalPositions(params: Map<String, String>): List<RouteBusPosition> {
        val rows = requestItems("arrive/getArrInfoByRouteAll", params)
        val seats = rows.seatsByVehicle()
        return rows.flatMap { row ->
            (1..2).mapNotNull { index ->
                val id = row.vehicleId(index.toString()) ?: return@mapNotNull null
                val order = row.text("sectOrd$index")?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                row.arrivalMessage("arrmsg$index") ?: return@mapNotNull null
                RouteBusPosition(order, id, fromArrival = true, remainingSeats = seats[id])
            }
        }.distinctBy { it.vehicleId }
    }

    override suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate> {
        return getRouteOptionsForStop(stop).map { option -> option.route }
    }

    override suspend fun getRouteOptionsForStop(stop: TransitStopCandidate): List<TransitRouteAtStop> {
        val arsId = stop.stop.providerIds.seoulArsId?.takeIf(String::isNotBlank)
            ?: stop.stop.displayId.takeIf(String::isNotBlank)
            ?: return emptyList()

        return requestItems(
            endpoint = "stationinfo/getStationByUid",
            parameters = mapOf("arsId" to arsId),
        ).mapNotNull { item -> item.toRouteAtStop() }
            .distinctBy { option ->
                option.route.route.providerIds.seoulBusRouteId
                    ?: option.route.route.routeNumber.value
            }
    }

    private suspend fun searchRoutes(query: String): List<TransitRouteCandidate> =
        requestItems(
            endpoint = "busRouteInfo/getBusRouteList",
            parameters = mapOf("strSrch" to query.withoutLeadingZeroesIfNumeric()),
        ).mapNotNull { item -> item.toRouteCandidateFromRouteSearch() }
            .distinctBy { it.route.providerIds.seoulBusRouteId ?: it.route.routeNumber.value }

    private suspend fun searchStops(query: String): List<TransitStopCandidate> =
        when {
            query.all(Char::isDigit) && query.length >= SEOUL_ARS_ID_LENGTH ->
                requestItems(
                    endpoint = "stationinfo/getStationByUid",
                    parameters = mapOf("arsId" to query),
                ).mapNotNull { item -> item.toStopCandidateFromStationUid() }
                    .distinctBy { it.stop.providerIds.seoulArsId ?: it.stop.displayId }

            query.all(Char::isDigit) -> emptyList()

            else -> searchStopsByName(query)
        }

    private suspend fun searchStopsByName(query: String): List<TransitStopCandidate> {
        val stops = requestItems(
            endpoint = "stationinfo/getStationByName",
            parameters = mapOf("stSrch" to query),
        ).mapNotNull { item -> item.toStopCandidateFromStationName() }
            .distinctBy { it.stop.providerIds.seoulArsId ?: it.stop.displayId }

        // Hints are optional. Broad names can return dozens of duplicate stops.
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(2_000) { stops.withDirectionHintsForDuplicateNames() } ?: stops
        }
    }

    private suspend fun requestItems(
        endpoint: String,
        parameters: Map<String, String>,
    ): List<Element> {
        val document = parseDocument(request(endpoint, parameters))
        val headerCode = document.documentElement.text("headerCd")
            ?: throw parseFailure("Seoul search response does not contain headerCd.")
        val headerMessage = document.documentElement.text("headerMsg") ?: ""

        if (headerCode == NO_RESULT_CODE) {
            return emptyList()
        }

        if (headerCode != SUCCESS_CODE) {
            throw BusStopDataException(
                reason = BusStopDataException.Reason.ApiRejected(
                    provider = PROVIDER,
                    code = headerCode,
                    providerMessage = headerMessage,
                ),
                message = "Seoul search rejected the request: $headerCode $headerMessage",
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
                message = "Seoul search network request failed.",
                cause = exception,
            )
        }
    }

    private suspend fun List<TransitStopCandidate>.withDirectionHintsForDuplicateNames(): List<TransitStopCandidate> {
        val duplicateGroups = groupBy { it.directionHintGroupKey() }
            .filterValues { it.size > 1 }

        if (duplicateGroups.isEmpty()) {
            return this
        }

        val hintsByStopKey = duplicateGroups.values
            .flatten()
            .distinctBy { it.stop.directionHintStopKey() }
            .take(6)
            .associate { stop ->
                val hints = try {
                    val arsId = stop.stop.providerIds.seoulArsId
                        ?: stop.stop.displayId
                    fetchDirectionHints(arsId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }

                stop.stop.directionHintStopKey() to hints
            }

        return map { stop ->
            val group = duplicateGroups[stop.directionHintGroupKey()]
                ?: return@map stop
            val hints = selectDirectionHints(
                stop = stop,
                group = group,
                hintsByStopKey = hintsByStopKey,
            )

            if (hints.isEmpty()) {
                stop
            } else {
                stop.copy(directionHints = hints)
            }
        }
    }

    private suspend fun fetchDirectionHints(arsId: String): List<TransitStopDirectionHint> =
        requestItems(
            endpoint = "stationinfo/getStationByUid",
            parameters = mapOf("arsId" to arsId),
        ).mapNotNull { item ->
            val routeNumber = item.text("rtNm") ?: item.text("busRouteAbrv") ?: return@mapNotNull null
            val destination = item.text("adirection") ?: return@mapNotNull null
            TransitStopDirectionHint(
                routeNumber = routeNumber,
                destination = destination,
            )
        }.distinctBy { it.routeNumber }

    private fun selectDirectionHints(
        stop: TransitStopCandidate,
        group: List<TransitStopCandidate>,
        hintsByStopKey: Map<String, List<TransitStopDirectionHint>>,
    ): List<TransitStopDirectionHint> {
        val groupHints = group.map { groupedStop ->
            hintsByStopKey[groupedStop.stop.directionHintStopKey()].orEmpty()
        }
        val routeOrder = groupHints
            .flatten()
            .map { it.routeNumber }
            .distinct()
        val distinguishingRouteNumbers = routeOrder.filter { routeNumber ->
            val destinations = groupHints.mapNotNull { hints ->
                hints.firstOrNull { it.routeNumber == routeNumber }?.destination
            }

            destinations.size == group.size && destinations.distinct().size > 1
        }
        val ownHints = hintsByStopKey[stop.stop.directionHintStopKey()].orEmpty()
        val distinguishingHints = distinguishingRouteNumbers
            .take(MAX_DIRECTION_HINTS)
            .mapNotNull { routeNumber ->
                ownHints.firstOrNull { it.routeNumber == routeNumber }
            }

        return distinguishingHints.ifEmpty {
            ownHints.take(MAX_DIRECTION_HINTS)
        }
    }

    private fun Element.toRouteCandidateFromRouteSearch(): TransitRouteCandidate? {
        val busRouteId = text("busRouteId") ?: return null
        val routeNumber = text("busRouteNm") ?: text("busRouteAbrv") ?: return null
        val start = text("stStationNm")
        val end = text("edStationNm")
        return routeCandidate(
            routeNumber = routeNumber,
            busRouteId = busRouteId,
            routeType = text("routeType"),
            displayName = buildRouteDisplayName(routeNumber, start, end),
        )
    }

    private fun Element.toRouteCandidateFromStation(): TransitRouteCandidate? {
        val busRouteId = text("busRouteId") ?: return null
        val routeNumber = text("rtNm") ?: text("busRouteAbrv") ?: return null
        val direction = text("adirection")
        return routeCandidate(
            routeNumber = routeNumber,
            busRouteId = busRouteId,
            routeType = text("routeType"),
            displayName = buildRouteDisplayName(routeNumber, null, direction),
        )
    }

    private fun Element.toRouteAtStop(): TransitRouteAtStop? {
        val route = toRouteCandidateFromStation() ?: return null
        val primaryMessage = arrivalMessage("arrmsg1")
        val secondaryMessage = arrivalMessage("arrmsg2")
        val arrivalPreview = if (primaryMessage == null && secondaryMessage == null) {
            null
        } else {
            StopRouteArrivalPreview(
                primaryMessage = primaryMessage,
                secondaryMessage = secondaryMessage,
            )
        }

        return TransitRouteAtStop(
            route = route,
            arrivalPreview = arrivalPreview,
        )
    }

    private fun Element.toStopCandidate(): TransitStopCandidate? {
        val arsId = text("arsId") ?: text("stationNo") ?: return null
        val stationId = text("station")
        val name = text("stationNm")
        return stopCandidate(
            arsId = arsId,
            stationId = stationId,
            name = name,
            stopLocation = toGeoCoordinate(),
        ).copy(
            routeOrder = text("seq")?.toIntOrNull(),
            sectionId = text("section")?.takeUnless { it == "0" },
            direction = text("direction"),
            isTurnaround = text("transYn") == "Y" || (stationId != null && stationId == text("trnstnid")),
        )
    }

    private fun Element.toStopCandidateFromStationName(): TransitStopCandidate? {
        val arsId = text("arsId") ?: return null
        val stationId = text("stId")
        val name = text("stNm")
        return stopCandidate(
            arsId = arsId,
            stationId = stationId,
            name = name,
            stopLocation = toGeoCoordinate(),
        )
    }

    private fun Element.toStopCandidateFromStationUid(): TransitStopCandidate? {
        val arsId = text("arsId") ?: return null
        val stationId = text("stId")
        val name = text("stNm")
        return stopCandidate(
            arsId = arsId,
            stationId = stationId,
            name = name,
            stopLocation = toGeoCoordinate(),
        )
    }

    private fun routeCandidate(
        routeNumber: String,
        busRouteId: String,
        routeType: String?,
        displayName: String,
    ): TransitRouteCandidate {
        val routeTypeCode = resolveRouteTypeCode(routeType, displayName)
        return TransitRouteCandidate(
            city = resolveRouteCity(routeTypeCode),
            route = TransitRouteRef(
                routeNumber = RouteNumber(routeNumber),
                providerIds = ProviderRouteIds(seoulBusRouteId = busRouteId),
                routeType = routeTypeCode?.let { code ->
                    TransitRouteType(
                        provider = PROVIDER,
                        code = code,
                    )
                },
            ),
            displayName = displayName,
        )
    }

    private fun stopCandidate(
        arsId: String,
        stationId: String?,
        name: String?,
        stopLocation: GeoCoordinate?,
    ): TransitStopCandidate =
        TransitStopCandidate(
            city = SEOUL_CITY,
            stop = TransitStopRef(
                displayId = arsId,
                displayName = name,
                providerIds = ProviderStopIds(
                    seoulArsId = arsId,
                    seoulStationId = stationId,
                ),
            ),
            stopLocation = stopLocation,
        )

    private fun Element.toGeoCoordinate(): GeoCoordinate? =
        geoCoordinateOrNull(
            latitude = text("gpsY")?.toDoubleOrNull(),
            longitude = text("gpsX")?.toDoubleOrNull(),
        )

    private fun buildRouteDisplayName(
        routeNumber: String,
        start: String?,
        end: String?,
    ): String =
        if (start.hasText() && end.hasText()) {
            "$routeNumber ($start -> $end)"
        } else if (end.hasText()) {
            "$routeNumber ($end)"
        } else {
            "${routeNumber}번"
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
                message = "Seoul search response could not be parsed.",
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
            // Android's XML parser support differs by API level.
        }
    }

    private fun Element.arrivalMessage(tagName: String): String? =
        text(tagName)?.takeUnless { message ->
            message == NO_ARRIVAL_MESSAGE || message == DEPARTURE_WAIT_MESSAGE
        }

    private fun parseFailure(message: String): BusStopDataException =
        BusStopDataException(
            reason = BusStopDataException.Reason.Parse(PROVIDER),
            message = message,
        )

    private fun TransitStopCandidate.directionHintGroupKey(): String =
        "${city.normalizedName}:${displayName}"

    private fun TransitStopRef.directionHintStopKey(): String =
        providerIds.seoulArsId ?: displayId

    private fun String?.hasText(): Boolean =
        !isNullOrBlank()

    private fun resolveRouteTypeCode(
        routeType: String?,
        displayName: String,
    ): String? =
        routeType?.takeIf(String::isNotBlank)
            ?: SEOUL_AIRPORT_ROUTE_TYPE.takeIf { displayName.contains(SEOUL_AIRPORT_KEYWORD) }

    private fun resolveRouteCity(routeTypeCode: String?): TransitCity =
        when (routeTypeCode?.trim()) {
            SEOUL_INCHEON_ROUTE_TYPE -> INCHEON_CITY
            SEOUL_GYEONGGI_ROUTE_TYPE -> GYEONGGI_CITY
            else -> SEOUL_CITY
        }

    companion object {
        private val PROVIDER = BusDataProvider.SEOUL
        private const val SUCCESS_CODE = "0"
        private const val NO_RESULT_CODE = "4"
        private const val SEOUL_ARS_ID_LENGTH = 5
        private const val MAX_DIRECTION_HINTS = 2
        private const val NO_ARRIVAL_MESSAGE = "없음"
        private const val DEPARTURE_WAIT_MESSAGE = "출발대기"
        private const val SEOUL_AIRPORT_ROUTE_TYPE = "1"
        private const val SEOUL_INCHEON_ROUTE_TYPE = "7"
        private const val SEOUL_GYEONGGI_ROUTE_TYPE = "8"
        private const val SEOUL_AIRPORT_KEYWORD = "\uacf5\ud56d"

        val SEOUL_CITY = TransitCity(
            displayName = "서울특별시",
            normalizedName = "seoul",
            providerIds = ProviderCityIds(isSeoul = true),
        )

        private val INCHEON_CITY = TransitCity(
            displayName = "\uC778\uCC9C",
            normalizedName = "incheon",
        )

        private val GYEONGGI_CITY = TransitCity(
            displayName = "\uACBD\uAE30",
            normalizedName = "gyeonggi",
        )
    }
}
