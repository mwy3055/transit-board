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

class TagoTransitSearchRepositoryTest {
    @Test
    fun `searches Incheon routes with route type names`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = createRepository(
            responses = listOf(
                tagoResponse(
                    """
                    [
                      {"routeid":"INCHEON-9100","routeno":"9100","routetp":"광역"}
                    ]
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = repository.search("9100")

        assertEquals(listOf("9100"), result.routes.map { it.route.routeNumber.value })
        assertEquals(listOf("\uC778\uCC9C"), result.routes.map { it.city.displayName })
        assertEquals("INCHEON-9100", result.routes.single().route.providerIds.tagoRouteId)
        assertEquals(
            TransitRouteType(
                provider = BusDataProvider.TAGO,
                code = "광역",
                name = "광역",
            ),
            result.routes.single().route.routeType,
        )
        assertEquals("/1613000/BusRouteInfoInqireService/getRouteNoList", requests.single().url.encodedPath)
        assertEquals("23", requests.single().url.parameters["cityCode"])
    }

    @Test
    fun `returns TAGO route stops`() = runTest {
        val repository = createRepository(
            responses = listOf(
                tagoResponse(
                    """
                    [
                      {
                        "nodeid":"NODE-1",
                        "nodenm":"First",
                        "nodeord":1,
                        "gpslati":37.4563,
                        "gpslong":126.7052
                      }
                    ]
                    """.trimIndent(),
                ),
            ),
        )

        val stops = repository.getStopsForRoute(
            TransitRouteCandidate(
                city = TagoTransitSearchRepository.INCHEON_CITY,
                route = TransitRouteRef(
                    routeNumber = RouteNumber("9100"),
                    providerIds = ProviderRouteIds(tagoRouteId = "INCHEON-9100"),
                ),
            ),
        )

        assertEquals(listOf("NODE-1"), stops.map { it.stop.displayId })
        assertEquals(listOf("NODE-1"), stops.map { it.stop.providerIds.tagoNodeId })
        assertEquals(listOf("First"), stops.map { it.stop.displayName })
        assertEquals(
            GeoCoordinate(latitude = 37.4563, longitude = 126.7052),
            stops.single().stopLocation,
        )
    }

    private fun createRepository(
        responses: List<String>,
        capturedRequests: MutableList<HttpRequestData> = mutableListOf(),
    ): TagoTransitSearchRepository {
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

        return TagoTransitSearchRepository(
            serviceKey = "fake-service-key",
            httpClient = HttpClient(engine),
            baseUrl = "https://example.test/1613000",
        )
    }

    private fun tagoResponse(itemJson: String): String =
        """
        {
          "response": {
            "header": {
              "resultCode": "00",
              "resultMsg": "OK"
            },
            "body": {
              "items": {
                "item": $itemJson
              }
            }
          }
        }
        """.trimIndent()
}
