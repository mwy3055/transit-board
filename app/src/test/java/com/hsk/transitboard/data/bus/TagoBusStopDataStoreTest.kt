package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class TagoBusStopDataStoreTest {
    @Test
    fun `requests TAGO parameters and returns two nearest approaching buses`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val store = createStore(
            responses = listOf(
                tagoResponse(
                    """
                    [
                      {"routeid":"ROUTE-202","routeno":"202"}
                    ]
                    """.trimIndent(),
                ),
                routeStopsResponse,
                tagoResponse(
                    """
                    [
                      {
                        "nodeid":"NODE-1",
                        "nodenm":"One",
                        "nodeord":1,
                        "routenm":"202",
                        "routetp":"간선",
                        "vehicleno":"BUS-1",
                        "gpslati":36.1,
                        "gpslong":127.1
                      },
                      {
                        "nodeid":"NODE-3",
                        "nodenm":"Three",
                        "nodeord":3,
                        "routenm":"202",
                        "routetp":"간선",
                        "vehicleno":"BUS-3",
                        "gpslati":36.3,
                        "gpslong":127.3
                      },
                      {
                        "nodeid":"NODE-4",
                        "nodenm":"Target",
                        "nodeord":4,
                        "routenm":"202",
                        "routetp":"간선",
                        "vehicleno":"BUS-4",
                        "gpslati":36.4,
                        "gpslong":127.4
                      },
                      {
                        "nodeid":"NODE-5",
                        "nodenm":"After",
                        "nodeord":5,
                        "routenm":"202",
                        "routetp":"간선",
                        "vehicleno":"BUS-5",
                        "gpslati":36.5,
                        "gpslong":127.5
                      }
                    ]
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = store.getApproachingBuses(tagoQuery(maxVehicles = 5))

        assertEquals(BusDataProvider.TAGO, result.provider)
        assertEquals("ROUTE-202", result.providerRouteId)
        assertEquals(4, result.targetStopOrder)
        assertEquals(1234L, result.fetchedAtMillis)
        assertEquals(listOf("BUS-4", "BUS-3"), result.vehicles.map { it.plateNumber })
        assertEquals(listOf(0, 1), result.vehicles.map { it.stopsAway })
        assertEquals(listOf(false, false), result.vehicles.map { it.viaTurnaround })
        assertEquals(2, result.vehicles.size)

        assertEquals(3, requests.size)
        assertEquals("/1613000/BusRouteInfoInqireService/getRouteNoList", requests[0].url.encodedPath)
        assertEquals("fake-service-key", requests[0].url.parameters["serviceKey"])
        assertEquals("json", requests[0].url.parameters["_type"])
        assertEquals("25", requests[0].url.parameters["cityCode"])
        assertEquals("202", requests[0].url.parameters["routeNo"])
        assertEquals("100", requests[0].url.parameters["numOfRows"])
        assertEquals("1", requests[0].url.parameters["pageNo"])

        assertEquals("/1613000/BusRouteInfoInqireService/getRouteAcctoThrghSttnList", requests[1].url.encodedPath)
        assertEquals("ROUTE-202", requests[1].url.parameters["routeId"])

        assertEquals("/1613000/BusLcInfoInqireService/getRouteAcctoBusLcList", requests[2].url.encodedPath)
        assertEquals("ROUTE-202", requests[2].url.parameters["routeId"])
    }

    @Test
    fun `parses object item responses`() = runTest {
        val store = createStore(
            responses = listOf(
                tagoResponse("""{"routeid":"ROUTE-202","routeno":"202"}"""),
                tagoResponse("""{"nodeid":"NODE-4","nodenm":"Target","nodeord":4}"""),
                tagoResponse(
                    """
                    {
                      "nodeid":"NODE-3",
                      "nodenm":"Three",
                      "nodeord":3,
                      "routenm":"202",
                      "routetp":"간선",
                      "vehicleno":"BUS-3"
                    }
                    """.trimIndent(),
                ),
            ),
        )

        val result = store.getApproachingBuses(tagoQuery())

        assertEquals(1, result.vehicles.size)
        assertEquals("BUS-3", result.vehicles.single().plateNumber)
        assertEquals(1, result.vehicles.single().stopsAway)
        assertEquals(false, result.vehicles.single().viaTurnaround)
    }

    @Test
    fun `uses turnaround bus when target stop is near route start`() = runTest {
        val store = createStore(
            responses = listOf(
                tagoResponse("""[{"routeid":"ROUTE-202","routeno":"202"}]"""),
                tenStopRouteResponse,
                tagoResponse(
                    """
                    [
                      {
                        "nodeid":"NODE-6",
                        "nodenm":"Six",
                        "nodeord":6,
                        "routenm":"202",
                        "routetp":"간선",
                        "vehicleno":"BUS-6"
                      }
                    ]
                    """.trimIndent(),
                ),
            ),
        )

        val result = store.getApproachingBuses(tagoQuery(nodeId = "NODE-3"))

        assertEquals(1, result.vehicles.size)
        val bus = result.vehicles.single()
        assertEquals("BUS-6", bus.plateNumber)
        assertEquals("Six", bus.currentStopName)
        assertEquals(6, bus.currentStopOrder)
        assertEquals(7, bus.stopsAway)
        assertEquals(true, bus.viaTurnaround)
    }

    @Test
    fun `returns empty success when no buses are approaching the target stop`() = runTest {
        val store = createStore(
            responses = listOf(
                tagoResponse("""[{"routeid":"ROUTE-202","routeno":"202"}]"""),
                routeStopsResponse,
                tagoResponse(
                    """
                    [
                      {"nodeid":"NODE-5","nodenm":"After","nodeord":5,"vehicleno":"BUS-5"}
                    ]
                    """.trimIndent(),
                ),
            ),
        )

        val result = store.getApproachingBuses(tagoQuery())

        assertEquals(emptyList<ApproachingBus>(), result.vehicles)
    }

    @Test
    fun `throws RouteNotFound when route number does not exactly match`() {
        val store = createStore(
            responses = listOf(
                tagoResponse("""[{"routeid":"ROUTE-202-1","routeno":"202-1"}]"""),
            ),
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(tagoQuery())
            }
        }

        assertInstanceOf(BusStopDataException.Reason.RouteNotFound::class.java, exception.reason)
    }

    @Test
    fun `throws AmbiguousRoute when exact route number has multiple route ids`() {
        val store = createStore(
            responses = listOf(
                tagoResponse(
                    """
                    [
                      {"routeid":"ROUTE-A","routeno":"202"},
                      {"routeid":"ROUTE-B","routeno":"202"}
                    ]
                    """.trimIndent(),
                ),
            ),
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(tagoQuery())
            }
        }

        val reason = assertInstanceOf(
            BusStopDataException.Reason.AmbiguousRoute::class.java,
            exception.reason,
        )
        assertEquals(listOf("ROUTE-A", "ROUTE-B"), reason.candidateRouteIds)
    }

    @Test
    fun `throws StopNotOnRoute when target node is absent from route stops`() {
        val store = createStore(
            responses = listOf(
                tagoResponse("""[{"routeid":"ROUTE-202","routeno":"202"}]"""),
                tagoResponse("""[{"nodeid":"OTHER-NODE","nodenm":"Other","nodeord":1}]"""),
            ),
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(tagoQuery())
            }
        }

        assertInstanceOf(BusStopDataException.Reason.StopNotOnRoute::class.java, exception.reason)
    }

    @Test
    fun `throws MissingProviderId before making request`() {
        val requests = mutableListOf<HttpRequestData>()
        val store = createStore(
            responses = emptyList(),
            capturedRequests = requests,
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(
                    tagoQuery().copy(
                        city = TransitCity(
                            displayName = "Unknown",
                            providerIds = ProviderCityIds(),
                        ),
                    ),
                )
            }
        }

        val reason = assertInstanceOf(
            BusStopDataException.Reason.MissingProviderId::class.java,
            exception.reason,
        )
        assertEquals("city.providerIds.tagoCityCode", reason.fieldName)
        assertEquals(emptyList<HttpRequestData>(), requests)
    }

    @Test
    fun `throws ApiRejected when TAGO result code is not success`() {
        val store = createStore(
            responses = listOf(
                tagoResponse(itemJson = "[]", resultCode = "99", resultMessage = "API Error"),
            ),
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(tagoQuery())
            }
        }

        val reason = assertInstanceOf(
            BusStopDataException.Reason.ApiRejected::class.java,
            exception.reason,
        )
        assertEquals("99", reason.code)
        assertEquals("API Error", reason.providerMessage)
    }

    @Test
    fun `throws Network when HTTP request fails`() {
        val engine = MockEngine {
            throw IOException("network down")
        }
        val store = TagoBusStopDataStore(
            serviceKey = "fake-service-key",
            httpClient = HttpClient(engine),
            baseUrl = "https://example.test/1613000",
            nowMillis = { 1234L },
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(tagoQuery())
            }
        }

        assertInstanceOf(BusStopDataException.Reason.Network::class.java, exception.reason)
    }

    @Test
    fun `throws Parse when JSON response is malformed`() {
        val store = createStore(responses = listOf("not-json"))

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(tagoQuery())
            }
        }

        assertInstanceOf(BusStopDataException.Reason.Parse::class.java, exception.reason)
    }

    private fun createStore(
        responses: List<String>,
        capturedRequests: MutableList<HttpRequestData> = mutableListOf(),
    ): TagoBusStopDataStore {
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

        return TagoBusStopDataStore(
            serviceKey = "fake-service-key",
            httpClient = HttpClient(engine),
            baseUrl = "https://example.test/1613000",
            nowMillis = { 1234L },
        )
    }

    private fun tagoQuery(
        maxVehicles: Int = 2,
        nodeId: String = "NODE-4",
    ): BusApproachQuery =
        BusApproachQuery(
            city = TransitCity(
                displayName = "Daejeon",
                providerIds = ProviderCityIds(tagoCityCode = "25"),
            ),
            routeNumber = RouteNumber("202"),
            stop = TransitStopRef(
                displayId = nodeId,
                displayName = "Target",
                providerIds = ProviderStopIds(tagoNodeId = nodeId),
            ),
            maxVehicles = maxVehicles,
        )

    private fun tagoResponse(
        itemJson: String,
        resultCode: String = "00",
        resultMessage: String = "OK",
    ): String =
        """
        {
          "response": {
            "header": {
              "resultCode": "$resultCode",
              "resultMsg": "$resultMessage"
            },
            "body": {
              "items": {
                "item": $itemJson
              },
              "totalCount": 1,
              "pageNo": 1,
              "numOfRows": 10
            }
          }
        }
        """.trimIndent()

    private val routeStopsResponse: String =
        tagoResponse(
            """
            [
              {"nodeid":"NODE-1","nodenm":"One","nodeord":1},
              {"nodeid":"NODE-2","nodenm":"Two","nodeord":2},
              {"nodeid":"NODE-3","nodenm":"Three","nodeord":3},
              {"nodeid":"NODE-4","nodenm":"Target","nodeord":4}
            ]
            """.trimIndent(),
        )

    private val tenStopRouteResponse: String =
        tagoResponse(
            """
            [
              {"nodeid":"NODE-1","nodenm":"One","nodeord":1},
              {"nodeid":"NODE-2","nodenm":"Two","nodeord":2},
              {"nodeid":"NODE-3","nodenm":"Three","nodeord":3},
              {"nodeid":"NODE-4","nodenm":"Four","nodeord":4},
              {"nodeid":"NODE-5","nodenm":"Five","nodeord":5},
              {"nodeid":"NODE-6","nodenm":"Six","nodeord":6},
              {"nodeid":"NODE-7","nodenm":"Seven","nodeord":7},
              {"nodeid":"NODE-8","nodenm":"Eight","nodeord":8},
              {"nodeid":"NODE-9","nodenm":"Nine","nodeord":9},
              {"nodeid":"NODE-10","nodenm":"Ten","nodeord":10}
            ]
            """.trimIndent(),
        )
}
