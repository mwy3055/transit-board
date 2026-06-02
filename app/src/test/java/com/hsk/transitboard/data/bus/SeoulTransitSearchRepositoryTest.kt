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
        assertEquals("104 (Start -> End)", result.routes.single().displayName)
        assertEquals(emptyList<TransitStopCandidate>(), result.stops)
        assertEquals("/api/rest/busRouteInfo/getBusRouteList", requests.single().url.encodedPath)
        assertEquals("104", requests.single().url.parameters["strSrch"])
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
                        <adirection>서울역버스환승센터</adirection>
                    </itemList>
                    <itemList>
                        <arsId>09168</arsId>
                        <busRouteId>100100014</busRouteId>
                        <rtNm>109</rtNm>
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
        assertEquals("104 (서울역버스환승센터)", routes.first().displayName)
        assertEquals("/api/rest/stationinfo/getStationByUid", requests.single().url.encodedPath)
        assertEquals("09168", requests.single().url.parameters["arsId"])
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
            baseUrl = "http://example.test/api/rest",
        )
    }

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
