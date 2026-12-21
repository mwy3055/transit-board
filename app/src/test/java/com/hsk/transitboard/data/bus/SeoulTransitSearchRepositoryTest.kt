package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SeoulTransitSearchRepositoryTest {
    @Test
    fun `searches routes by route number and normalizes leading zeroes`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = createRepository(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <busRouteId>100100009</busRouteId>
                        <busRouteNm>104</busRouteNm>
                        <busRouteAbrv>104</busRouteAbrv>
                        <routeType>3</routeType>
                        <stStationNm>Start</stStationNm>
                        <edStationNm>End</edStationNm>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = repository.search("0104")

        assertEquals(listOf("104"), result.routes.map { it.route.routeNumber.value })
        assertEquals("100100009", result.routes.single().route.providerIds.seoulBusRouteId)
        assertEquals(
            TransitRouteType(provider = BusDataProvider.SEOUL, code = "3"),
            result.routes.single().route.routeType,
        )
        assertEquals("104 (Start -> End)", result.routes.single().displayName)
        assertEquals(emptyList<TransitStopCandidate>(), result.stops)
        assertEquals("http", requests.single().url.protocol.name)
        assertEquals("ws.bus.go.kr", requests.single().url.host)
        assertEquals("/api/rest/busRouteInfo/getBusRouteList", requests.single().url.encodedPath)
        assertEquals("104", requests.single().url.parameters["strSrch"])
    }

    @Test
    fun `uses regional city labels for Seoul API regional route types`() = runTest {
        val repository = createRepository(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <busRouteId>2000004104</busRouteId>
                        <busRouteNm>4104용인</busRouteNm>
                        <busRouteAbrv>4104</busRouteAbrv>
                        <routeType>8</routeType>
                        <stStationNm>Yongin</stStationNm>
                        <edStationNm>Seoul Station</edStationNm>
                    </itemList>
                    <itemList>
                        <busRouteId>3000009100</busRouteId>
                        <busRouteNm>9100인천</busRouteNm>
                        <busRouteAbrv>9100</busRouteAbrv>
                        <routeType>7</routeType>
                        <stStationNm>Incheon</stStationNm>
                        <edStationNm>Gangnam</edStationNm>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
        )

        val routes = repository.search("104").routes

        assertEquals(listOf("4104용인", "9100인천"), routes.map { it.route.routeNumber.value })
        assertEquals(listOf("\uACBD\uAE30", "\uC778\uCC9C"), routes.map { it.city.displayName })
        assertEquals(listOf("gyeonggi", "incheon"), routes.map { it.city.normalizedName })
        assertEquals(listOf(false, false), routes.map { it.city.providerIds.isSeoul })
        assertEquals(listOf("8", "7"), routes.map { it.route.routeType?.code })
    }

    @Test
    fun `infers airport route type from Seoul route search display name`() = runTest {
        val incheonAirport = "\uC778\uCC9C\uACF5\uD56D"
        val repository = createRepository(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <busRouteId>1001006104</busRouteId>
                        <busRouteNm>6104</busRouteNm>
                        <busRouteAbrv>6104</busRouteAbrv>
                        <stStationNm>City Airport</stStationNm>
                        <edStationNm>$incheonAirport</edStationNm>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
        )

        val result = repository.search("6104")

        assertEquals(listOf("6104"), result.routes.map { it.route.routeNumber.value })
        assertEquals(
            TransitRouteType(provider = BusDataProvider.SEOUL, code = "1"),
            result.routes.single().route.routeType,
        )
    }

    @Test
    fun `searches stops by Seoul ars id`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = createRepository(
            responses = listOf(
                seoulResponse(itemXml = "", headerCode = "4", headerMessage = "No data"),
                seoulResponse(
                    """
                    <itemList>
                        <stId>108000080</stId>
                        <stNm>송천초등학교.미아뉴타운입구</stNm>
                        <arsId>09168</arsId>
                        <busRouteId>100100009</busRouteId>
                        <rtNm>104</rtNm>
                    </itemList>
                    <itemList>
                        <stId>108000080</stId>
                        <stNm>송천초등학교.미아뉴타운입구</stNm>
                        <arsId>09168</arsId>
                        <busRouteId>100100014</busRouteId>
                        <rtNm>109</rtNm>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = repository.search("09168")

        assertEquals(emptyList<TransitRouteCandidate>(), result.routes)
        assertEquals(listOf("09168"), result.stops.map { it.stop.displayId })
        assertEquals("108000080", result.stops.single().stop.providerIds.seoulStationId)
        assertEquals(
            "송천초등학교.미아뉴타운입구",
            result.stops.single().stop.displayName,
        )
        assertEquals("/api/rest/busRouteInfo/getBusRouteList", requests[0].url.encodedPath)
        assertEquals("9168", requests[0].url.parameters["strSrch"])
        assertEquals("/api/rest/stationinfo/getStationByUid", requests[1].url.encodedPath)
        assertEquals("09168", requests[1].url.parameters["arsId"])
    }

    @Test
    fun `returns stops for selected route`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = createRepository(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09168</arsId>
                        <station>108000080</station>
                        <gpsX>127.0184</gpsX>
                        <gpsY>37.6265</gpsY>
                        <stationNm>송천초등학교.미아뉴타운입구</stationNm>
                    </itemList>
                    <itemList>
                        <arsId>09169</arsId>
                        <station>108000081</station>
                        <stationNm>미아초교</stationNm>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val stops = repository.getStopsForRoute(
            TransitRouteCandidate(
                city = seoul,
                route = TransitRouteRef(
                    routeNumber = RouteNumber("104"),
                    providerIds = ProviderRouteIds(seoulBusRouteId = "100100009"),
                ),
            ),
        )

        assertEquals(listOf("09168", "09169"), stops.map { it.stop.displayId })
        assertEquals(listOf("108000080", "108000081"), stops.map { it.stop.providerIds.seoulStationId })
        assertEquals(
            GeoCoordinate(latitude = 37.6265, longitude = 127.0184),
            stops.first().stopLocation,
        )
        assertEquals(null, stops.last().stopLocation)
        assertEquals("/api/rest/busRouteInfo/getStaionByRoute", requests.single().url.encodedPath)
        assertEquals("100100009", requests.single().url.parameters["busRouteId"])
    }

    @Test
    fun `returns routes for selected stop`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = createRepository(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09168</arsId>
                        <busRouteId>100100009</busRouteId>
                        <rtNm>104</rtNm>
                        <routeType>3</routeType>
                        <adirection>서울역버스환승센터</adirection>
                    </itemList>
                    <itemList>
                        <arsId>09168</arsId>
                        <busRouteId>100100014</busRouteId>
                        <rtNm>109</rtNm>
                        <routeType>4</routeType>
                        <adirection>광화문</adirection>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val routes = repository.getRoutesForStop(
            TransitStopCandidate(
                city = seoul,
                stop = TransitStopRef(
                    displayId = "09168",
                    providerIds = ProviderStopIds(seoulArsId = "09168"),
                ),
            ),
        )

        assertEquals(listOf("104", "109"), routes.map { it.route.routeNumber.value })
        assertEquals(listOf("100100009", "100100014"), routes.map { it.route.providerIds.seoulBusRouteId })
        assertEquals(
            listOf(
                TransitRouteType(provider = BusDataProvider.SEOUL, code = "3"),
                TransitRouteType(provider = BusDataProvider.SEOUL, code = "4"),
            ),
            routes.map { it.route.routeType },
        )
        assertEquals("104 (서울역버스환승센터)", routes.first().displayName)
        assertEquals("/api/rest/stationinfo/getStationByUid", requests.single().url.encodedPath)
        assertEquals("09168", requests.single().url.parameters["arsId"])
    }

    @Test
    fun `returns route options with both arrival messages from one station request`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = createRepository(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09168</arsId>
                        <busRouteId>100100009</busRouteId>
                        <rtNm>104</rtNm>
                        <routeType>3</routeType>
                        <adirection>City Hall</adirection>
                        <arrmsg1>3 minutes 12 seconds</arrmsg1>
                        <arrmsg2>9 minutes 1 second</arrmsg2>
                    </itemList>
                    <itemList>
                        <arsId>09168</arsId>
                        <busRouteId>100100014</busRouteId>
                        <rtNm>109</rtNm>
                        <routeType>4</routeType>
                        <adirection>Downtown</adirection>
                        <arrmsg1>Approaching</arrmsg1>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val options = repository.getRouteOptionsForStop(seoulStop())

        assertEquals(listOf("104", "109"), options.map { it.route.route.routeNumber.value })
        assertEquals(
            listOf(
                StopRouteArrivalPreview(
                    primaryMessage = "3 minutes 12 seconds",
                    secondaryMessage = "9 minutes 1 second",
                ),
                StopRouteArrivalPreview(primaryMessage = "Approaching"),
            ),
            options.map { it.arrivalPreview },
        )
        assertEquals(1, requests.size)
        assertEquals("/api/rest/stationinfo/getStationByUid", requests.single().url.encodedPath)
        assertEquals("09168", requests.single().url.parameters["arsId"])
    }

    @Test
    fun `normalizes unavailable arrival messages without dropping routes`() = runTest {
        val noArrival = "\uC5C6\uC74C"
        val departureWait = "\uCD9C\uBC1C\uB300\uAE30"
        val serviceEnded = "\uC6B4\uD589\uC885\uB8CC"
        val repository = createRepository(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <busRouteId>route-104</busRouteId>
                        <rtNm>104</rtNm>
                        <arrmsg1>   </arrmsg1>
                        <arrmsg2>$noArrival</arrmsg2>
                    </itemList>
                    <itemList>
                        <busRouteId>route-109</busRouteId>
                        <rtNm>109</rtNm>
                        <arrmsg1>$departureWait</arrmsg1>
                    </itemList>
                    <itemList>
                        <busRouteId>route-152</busRouteId>
                        <rtNm>152</rtNm>
                    </itemList>
                    <itemList>
                        <busRouteId>route-273</busRouteId>
                        <rtNm>273</rtNm>
                        <arrmsg1>$noArrival</arrmsg1>
                        <arrmsg2>5 minutes</arrmsg2>
                    </itemList>
                    <itemList>
                        <busRouteId>route-421</busRouteId>
                        <rtNm>421</rtNm>
                        <arrmsg1>$serviceEnded</arrmsg1>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
        )

        val options = repository.getRouteOptionsForStop(seoulStop())

        assertEquals(listOf("104", "109", "152", "273", "421"), options.map { it.route.route.routeNumber.value })
        assertEquals(
            listOf(
                null,
                null,
                null,
                StopRouteArrivalPreview(secondaryMessage = "5 minutes"),
                StopRouteArrivalPreview(primaryMessage = serviceEnded),
            ),
            options.map { it.arrivalPreview },
        )
    }

    @Test
    fun `infers airport route type from Seoul stop route direction`() = runTest {
        val incheonAirport = "\uC778\uCC9C\uACF5\uD56D"
        val repository = createRepository(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09168</arsId>
                        <busRouteId>1001006104</busRouteId>
                        <rtNm>6104</rtNm>
                        <adirection>$incheonAirport</adirection>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
        )

        val routes = repository.getRoutesForStop(
            TransitStopCandidate(
                city = seoul,
                stop = TransitStopRef(
                    displayId = "09168",
                    providerIds = ProviderStopIds(seoulArsId = "09168"),
                ),
            ),
        )

        assertEquals(listOf("6104"), routes.map { it.route.routeNumber.value })
        assertEquals(
            TransitRouteType(provider = BusDataProvider.SEOUL, code = "1"),
            routes.single().route.routeType,
        )
    }

    @Test
    fun `adds direction hints that distinguish duplicate stop names`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = createRepository(
            responses = listOf(
                seoulResponse(itemXml = "", headerCode = "4", headerMessage = "No data"),
                seoulResponse(
                    """
                    <itemList>
                        <stId>100000001</stId>
                        <stNm>Shared Stop</stNm>
                        <arsId>11111</arsId>
                    </itemList>
                    <itemList>
                        <stId>100000002</stId>
                        <stNm>Shared Stop</stNm>
                        <arsId>22222</arsId>
                    </itemList>
                    """.trimIndent(),
                ),
                seoulResponse(
                    """
                    <itemList>
                        <arsId>11111</arsId>
                        <busRouteId>route-104-a</busRouteId>
                        <rtNm>104</rtNm>
                        <adirection>North Terminal</adirection>
                    </itemList>
                    <itemList>
                        <arsId>11111</arsId>
                        <busRouteId>route-109-a</busRouteId>
                        <rtNm>109</rtNm>
                        <adirection>Downtown</adirection>
                    </itemList>
                    """.trimIndent(),
                ),
                seoulResponse(
                    """
                    <itemList>
                        <arsId>22222</arsId>
                        <busRouteId>route-104-b</busRouteId>
                        <rtNm>104</rtNm>
                        <adirection>South Terminal</adirection>
                    </itemList>
                    <itemList>
                        <arsId>22222</arsId>
                        <busRouteId>route-109-b</busRouteId>
                        <rtNm>109</rtNm>
                        <adirection>Uptown</adirection>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = repository.search("Shared")

        assertEquals(listOf("11111", "22222"), result.stops.map { it.stop.displayId })
        assertEquals(
            listOf(
                TransitStopDirectionHint(routeNumber = "104", destination = "North Terminal"),
                TransitStopDirectionHint(routeNumber = "109", destination = "Downtown"),
            ),
            result.stops[0].directionHints,
        )
        assertEquals(
            listOf(
                TransitStopDirectionHint(routeNumber = "104", destination = "South Terminal"),
                TransitStopDirectionHint(routeNumber = "109", destination = "Uptown"),
            ),
            result.stops[1].directionHints,
        )
        assertEquals(
            listOf(
                "/api/rest/busRouteInfo/getBusRouteList",
                "/api/rest/stationinfo/getStationByName",
                "/api/rest/stationinfo/getStationByUid",
                "/api/rest/stationinfo/getStationByUid",
            ),
            requests.map { it.url.encodedPath },
        )
        assertEquals("11111", requests[2].url.parameters["arsId"])
        assertEquals("22222", requests[3].url.parameters["arsId"])
    }

    @Test
    fun `does not fetch direction hints for a single stop name result`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = createRepository(
            responses = listOf(
                seoulResponse(itemXml = "", headerCode = "4", headerMessage = "No data"),
                seoulResponse(
                    """
                    <itemList>
                        <stId>100000001</stId>
                        <stNm>Solo Stop</stNm>
                        <arsId>11111</arsId>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = repository.search("Solo")

        assertEquals(listOf("11111"), result.stops.map { it.stop.displayId })
        assertEquals(emptyList<TransitStopDirectionHint>(), result.stops.single().directionHints)
        assertEquals(
            listOf(
                "/api/rest/busRouteInfo/getBusRouteList",
                "/api/rest/stationinfo/getStationByName",
            ),
            requests.map { it.url.encodedPath },
        )
    }

    @Test
    fun `falls back to first routes when duplicate stops have no distinguishing common route`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = createRepository(
            responses = listOf(
                seoulResponse(itemXml = "", headerCode = "4", headerMessage = "No data"),
                seoulResponse(
                    """
                    <itemList>
                        <stId>100000001</stId>
                        <stNm>Shared Stop</stNm>
                        <arsId>11111</arsId>
                    </itemList>
                    <itemList>
                        <stId>100000002</stId>
                        <stNm>Shared Stop</stNm>
                        <arsId>22222</arsId>
                    </itemList>
                    """.trimIndent(),
                ),
                seoulResponse(
                    """
                    <itemList>
                        <arsId>11111</arsId>
                        <busRouteId>route-104-a</busRouteId>
                        <rtNm>104</rtNm>
                        <adirection>Same Terminal</adirection>
                    </itemList>
                    <itemList>
                        <arsId>11111</arsId>
                        <busRouteId>route-105-a</busRouteId>
                        <rtNm>105</rtNm>
                        <adirection>West Terminal</adirection>
                    </itemList>
                    """.trimIndent(),
                ),
                seoulResponse(
                    """
                    <itemList>
                        <arsId>22222</arsId>
                        <busRouteId>route-104-b</busRouteId>
                        <rtNm>104</rtNm>
                        <adirection>Same Terminal</adirection>
                    </itemList>
                    <itemList>
                        <arsId>22222</arsId>
                        <busRouteId>route-106-b</busRouteId>
                        <rtNm>106</rtNm>
                        <adirection>East Terminal</adirection>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = repository.search("Shared")

        assertEquals(
            listOf(
                TransitStopDirectionHint(routeNumber = "104", destination = "Same Terminal"),
                TransitStopDirectionHint(routeNumber = "105", destination = "West Terminal"),
            ),
            result.stops[0].directionHints,
        )
        assertEquals(
            listOf(
                TransitStopDirectionHint(routeNumber = "104", destination = "Same Terminal"),
                TransitStopDirectionHint(routeNumber = "106", destination = "East Terminal"),
            ),
            result.stops[1].directionHints,
        )
        assertEquals(4, requests.size)
    }

    private fun createRepository(
        responses: List<String>,
        capturedRequests: MutableList<HttpRequestData> = mutableListOf(),
    ): SeoulTransitSearchRepository {
        var responseIndex = 0
        val engine = MockEngine { request ->
            capturedRequests += request
            val response = responses.getOrNull(responseIndex)
                ?: error("No mock response for request ${request.url}")
            responseIndex += 1

            respond(
                content = response,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }

        return SeoulTransitSearchRepository(
            serviceKey = "fake-service-key",
            httpClient = HttpClient(engine),
        )
    }

    private fun seoulStop(): TransitStopCandidate =
        TransitStopCandidate(
            city = seoul,
            stop = TransitStopRef(
                displayId = "09168",
                providerIds = ProviderStopIds(seoulArsId = "09168"),
            ),
        )

    private fun seoulResponse(
        itemXml: String,
        headerCode: String = "0",
        headerMessage: String = "OK",
    ): String =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <ServiceResult>
            <msgHeader>
                <headerCd>$headerCode</headerCd>
                <headerMsg>$headerMessage</headerMsg>
                <itemCount>1</itemCount>
            </msgHeader>
            <msgBody>
                $itemXml
            </msgBody>
        </ServiceResult>
        """.trimIndent().trim()

    private val seoul = TransitCity(
        displayName = "서울특별시",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )
}
