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

class GbisBusStopDataStoreTest {
    @Test
    fun `requests GBIS route stops and locations with route id`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val store = createStore(
            responses = listOf(
                routeStopsResponse,
                gbisResponse(
                    itemKey = "busLocationList",
                    itemJson = """
                    [
                      {
                        "stationId":"STATION-2",
                        "stationName":"Two",
                        "stationSeq":2,
                        "vehId":"VEH-2",
                        "plateNo":"BUS-2",
                        "gpsY":37.2,
                        "gpsX":127.2
                      },
                      {
                        "stationId":"STATION-4",
                        "stationName":"Target",
                        "stationSeq":4,
                        "vehId":"VEH-4",
                        "plateNo":"BUS-4",
                        "gpsY":37.4,
                        "gpsX":127.4
                      },
                      {
                        "stationId":"STATION-5",
                        "stationName":"After",
                        "stationSeq":5,
                        "vehId":"VEH-5",
                        "plateNo":"BUS-5"
                      }
                    ]
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = store.getApproachingBuses(gbisQuery(maxVehicles = 5))

        assertEquals(BusDataProvider.GBIS, result.provider)
        assertEquals("ROUTE-88", result.providerRouteId)
        assertEquals(4, result.targetStopOrder)
        assertEquals(1234L, result.fetchedAtMillis)
        assertEquals(listOf("BUS-4", "BUS-2"), result.vehicles.map { it.plateNumber })
        assertEquals(listOf(0, 2), result.vehicles.map { it.stopsAway })
        assertEquals(listOf(false, false), result.vehicles.map { it.viaTurnaround })
        assertEquals(2, result.vehicles.size)

        assertEquals(2, requests.size)
        assertEquals("/6410000/busrouteservice/v2/getBusRouteStationListv2", requests[0].url.encodedPath)
        assertEquals("fake-service-key", requests[0].url.parameters["serviceKey"])
        assertEquals("json", requests[0].url.parameters["format"])
        assertEquals("ROUTE-88", requests[0].url.parameters["routeId"])

        assertEquals("/6410000/buslocationservice/v2/getBusLocationListv2", requests[1].url.encodedPath)
        assertEquals("ROUTE-88", requests[1].url.parameters["routeId"])
    }

    @Test
    fun `finds GBIS route id when provider route id is absent`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val store = createStore(
            responses = listOf(
                gbisResponse(
                    itemKey = "busRouteList",
                    itemJson = """{"routeId":"ROUTE-88","routeName":"88"}""",
                ),
                routeStopsResponse,
                gbisResponse(
                    itemKey = "busLocationList",
                    itemJson = """{"stationId":"STATION-3","stationName":"Three","stationSeq":3,"plateNo":"BUS-3"}""",
                ),
            ),
            capturedRequests = requests,
        )

        val result = store.getApproachingBuses(
            gbisQuery().copy(providerRouteIds = ProviderRouteIds()),
        )

        assertEquals("ROUTE-88", result.providerRouteId)
        assertEquals(listOf("BUS-3"), result.vehicles.map { it.plateNumber })
        assertEquals("/6410000/busrouteservice/v2/getBusRouteListv2", requests[0].url.encodedPath)
        assertEquals("88", requests[0].url.parameters["keyword"])
    }

    @Test
    fun `uses turnaround bus when target stop is near route start`() = runTest {
        val store = createStore(
            responses = listOf(
                tenStopRouteResponse,
                gbisResponse(
                    itemKey = "busLocationList",
                    itemJson = """
                    {
                      "stationId":"STATION-6",
                      "stationName":"Six",
                      "stationSeq":6,
                      "plateNo":"BUS-6"
                    }
                    """.trimIndent(),
                ),
            ),
        )

        val result = store.getApproachingBuses(gbisQuery(stationId = "STATION-3"))

        assertEquals(1, result.vehicles.size)
        val bus = result.vehicles.single()
        assertEquals("BUS-6", bus.plateNumber)
        assertEquals("Six", bus.currentStopName)
        assertEquals(6, bus.currentStopOrder)
        assertEquals(7, bus.stopsAway)
        assertEquals(true, bus.viaTurnaround)
    }

    @Test
    fun `throws MissingProviderId before request`() {
        val requests = mutableListOf<HttpRequestData>()
        val store = createStore(
            responses = emptyList(),
            capturedRequests = requests,
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(
                    gbisQuery().copy(
                        stop = TransitStopRef(displayId = "STATION-4"),
                    ),
                )
            }
        }

        val reason = assertInstanceOf(
            BusStopDataException.Reason.MissingProviderId::class.java,
            exception.reason,
        )
        assertEquals("stop.providerIds.gbisStationId", reason.fieldName)
        assertEquals(emptyList<HttpRequestData>(), requests)
    }

    @Test
    fun `throws ApiRejected when GBIS result code is not success`() {
        val store = createStore(
            responses = listOf(
                gbisResponse(
                    itemKey = "busRouteStationList",
                    itemJson = "[]",
                    resultCode = "99",
                    resultMessage = "API Error",
                ),
            ),
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(gbisQuery())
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
        val store = GbisBusStopDataStore(
            serviceKey = "fake-service-key",
            httpClient = HttpClient(engine),
            baseUrl = "https://example.test/6410000",
            nowMillis = { 1234L },
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(gbisQuery())
            }
        }

        assertInstanceOf(BusStopDataException.Reason.Network::class.java, exception.reason)
    }

    @Test
    fun `throws Parse when JSON response is malformed`() {
        val store = createStore(responses = listOf("not-json"))

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(gbisQuery())
            }
        }

        assertInstanceOf(BusStopDataException.Reason.Parse::class.java, exception.reason)
    }

    private fun createStore(
        responses: List<String>,
        capturedRequests: MutableList<HttpRequestData> = mutableListOf(),
    ): GbisBusStopDataStore {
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

        return GbisBusStopDataStore(
            serviceKey = "fake-service-key",
            httpClient = HttpClient(engine),
            baseUrl = "https://example.test/6410000",
            nowMillis = { 1234L },
        )
    }

    private fun gbisQuery(
        maxVehicles: Int = 2,
        stationId: String = "STATION-4",
    ): BusApproachQuery =
        BusApproachQuery(
            city = TransitCity(
                displayName = "Bucheon",
                providerIds = ProviderCityIds(gbisAreaId = "2"),
            ),
            routeNumber = RouteNumber("88"),
            stop = TransitStopRef(
                displayId = stationId,
                displayName = "Target",
                providerIds = ProviderStopIds(gbisStationId = stationId),
            ),
            providerRouteIds = ProviderRouteIds(gbisRouteId = "ROUTE-88"),
            maxVehicles = maxVehicles,
        )

    private fun gbisResponse(
        itemKey: String,
        itemJson: String,
        resultCode: String = "0",
        resultMessage: String = "OK",
    ): String =
        """
        {
          "response": {
            "msgHeader": {
              "resultCode": "$resultCode",
              "resultMessage": "$resultMessage"
            },
            "msgBody": {
              "$itemKey": $itemJson
            }
          }
        }
        """.trimIndent()

    private val routeStopsResponse: String =
        gbisResponse(
            itemKey = "busRouteStationList",
            itemJson = """
            [
              {"stationId":"STATION-1","stationName":"One","stationSeq":1},
              {"stationId":"STATION-2","stationName":"Two","stationSeq":2},
              {"stationId":"STATION-3","stationName":"Three","stationSeq":3},
              {"stationId":"STATION-4","stationName":"Target","stationSeq":4}
            ]
            """.trimIndent(),
        )

    private val tenStopRouteResponse: String =
        gbisResponse(
            itemKey = "busRouteStationList",
            itemJson = """
            [
              {"stationId":"STATION-1","stationName":"One","stationSeq":1},
              {"stationId":"STATION-2","stationName":"Two","stationSeq":2},
              {"stationId":"STATION-3","stationName":"Three","stationSeq":3},
              {"stationId":"STATION-4","stationName":"Four","stationSeq":4},
              {"stationId":"STATION-5","stationName":"Five","stationSeq":5},
              {"stationId":"STATION-6","stationName":"Six","stationSeq":6},
              {"stationId":"STATION-7","stationName":"Seven","stationSeq":7},
              {"stationId":"STATION-8","stationName":"Eight","stationSeq":8},
              {"stationId":"STATION-9","stationName":"Nine","stationSeq":9},
              {"stationId":"STATION-10","stationName":"Ten","stationSeq":10}
            ]
            """.trimIndent(),
        )
}
