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

class GbisTransitSearchRepositoryTest {
    @Test
    fun `searches Gyeonggi routes with route type names`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = createRepository(
            responses = listOf(
                gbisResponse(
                    itemKey = "busRouteList",
                    itemJson = """
                    [
                      {
                        "routeId": 241000011,
                        "routeName": "88",
                        "routeTypeCd": 13,
                        "routeTypeName": "일반형시내버스",
                        "regionName": "부천",
                        "districtCd": 2,
                        "startStationName": "대장공영차고지",
                        "endStationName": "여의도환승센터"
                      }
                    ]
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = repository.search("88")

        assertEquals(listOf("88"), result.routes.map { it.route.routeNumber.value })
        assertEquals(listOf("부천"), result.routes.map { it.city.displayName })
        assertEquals("241000011", result.routes.single().route.providerIds.gbisRouteId)
        assertEquals(
            TransitRouteType(
                provider = BusDataProvider.GBIS,
                code = "13",
                name = "일반형시내버스",
            ),
            result.routes.single().route.routeType,
        )
        assertEquals("88 (대장공영차고지 -> 여의도환승센터)", result.routes.single().displayName)
        assertEquals("/6410000/busrouteservice/v2/getBusRouteListv2", requests.single().url.encodedPath)
        assertEquals("json", requests.single().url.parameters["format"])
        assertEquals("88", requests.single().url.parameters["keyword"])
    }

    @Test
    fun `returns Gyeonggi stops for route`() = runTest {
        val repository = createRepository(
            responses = listOf(
                gbisResponse(
                    itemKey = "busRouteStationList",
                    itemJson = """
                    [
                      {
                        "stationId": 210000001,
                        "mobileNo": 12345,
                        "stationName": "First Stop",
                        "regionName": "부천",
                        "districtCd": 2,
                        "x": 126.7662,
                        "y": 37.5034
                      }
                    ]
                    """.trimIndent(),
                ),
            ),
        )

        val stops = repository.getStopsForRoute(
            TransitRouteCandidate(
                city = TransitCity(
                    displayName = "부천",
                    normalizedName = "bucheon",
                    providerIds = ProviderCityIds(gbisAreaId = "2"),
                ),
                route = TransitRouteRef(
                    routeNumber = RouteNumber("88"),
                    providerIds = ProviderRouteIds(gbisRouteId = "241000011"),
                ),
            ),
        )

        assertEquals(listOf("12345"), stops.map { it.stop.displayId })
        assertEquals(listOf("210000001"), stops.map { it.stop.providerIds.gbisStationId })
        assertEquals(listOf("First Stop"), stops.map { it.stop.displayName })
        assertEquals(
            GeoCoordinate(latitude = 37.5034, longitude = 126.7662),
            stops.single().stopLocation,
        )
    }

    @Test
    fun `reads a single route from an unwrapped response`() = runTest {
        val response = """
            {
              "msgHeader": {"resultCode": " 0 "},
              "msgBody": {"busRouteList": {"routeId": 123, "routeName": " 88 "}}
            }
        """.trimIndent()
        val route = createRepository(listOf(response)).search("88").routes.single().route

        assertEquals("123", route.providerIds.gbisRouteId)
        assertEquals("88", route.routeNumber.value)
    }

    @Test
    fun `returns no routes for the no-result code even if a body is present`() = runTest {
        val response = gbisResponse("busRouteList", """{"routeId":123,"routeName":"88"}""", resultCode = 4)

        assertEquals(TransitSearchResults.Empty, createRepository(listOf(response)).search("88"))
    }

    private fun createRepository(
        responses: List<String>,
        capturedRequests: MutableList<HttpRequestData> = mutableListOf(),
    ): GbisTransitSearchRepository {
        var responseIndex = 0
        val engine = MockEngine { request ->
            capturedRequests += request
            val response = responses.getOrNull(responseIndex)
                ?: error("No mock response for request ${request.url}")
            responseIndex += 1

            respond(
                content = response,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }

        return GbisTransitSearchRepository(
            serviceKey = "fake-service-key",
            httpClient = HttpClient(engine),
            baseUrl = "https://example.test/6410000/busrouteservice/v2",
        )
    }

    private fun gbisResponse(
        itemKey: String,
        itemJson: String,
        resultCode: Int = 0,
        resultMessage: String = "OK",
    ): String =
        """
        {
          "response": {
            "comMsgHeader": "",
            "msgHeader": {
              "queryTime": "2026-06-27 19:00:00.000",
              "resultCode": $resultCode,
              "resultMessage": "$resultMessage"
            },
            "msgBody": {
              "$itemKey": $itemJson
            }
          }
        }
        """.trimIndent()
}
