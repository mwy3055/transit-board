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
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class SeoulBusStopDataStoreTest {
    @Test
    fun `uses Seoul route id to request arrivals directly`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09167</arsId>
                        <stId>111000001</stId>
                        <stNm>Other</stNm>
                        <staOrd>11</staOrd>
                    </itemList>
                    <itemList>
                        <arsId>09168</arsId>
                        <stId>111000002</stId>
                        <stNm>Target</stNm>
                        <staOrd>12</staOrd>
                        <routeType>3</routeType>
                        <arrmsg1>3 minutes 12 seconds</arrmsg1>
                        <arrmsg2>9 minutes 1 second</arrmsg2>
                        <exps1>192</exps1>
                        <exps2>541</exps2>
                        <vehId1>1234</vehId1>
                        <vehId2>5678</vehId2>
                        <stationNm1>Previous A</stationNm1>
                        <stationNm2>Previous B</stationNm2>
                        <sectOrd1>11</sectOrd1>
                        <sectOrd2>9</sectOrd2>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = store.getApproachingBuses(seoulQuery())

        assertEquals(BusDataProvider.SEOUL, result.provider)
        assertEquals("100100009", result.providerRouteId)
        assertEquals(12, result.targetStopOrder)
        assertEquals("111000002", result.stop.providerIds.seoulStationId)
        assertEquals(listOf("1234", "5678"), result.vehicles.map { it.vehicleId })
        assertEquals(listOf("3 minutes 12 seconds", "9 minutes 1 second"), result.vehicles.map { it.arrivalMessage })
        assertEquals(listOf(192, 541), result.vehicles.map { it.estimatedArrivalSeconds })
        assertEquals(listOf(1, 3), result.vehicles.map { it.stopsAway })
        assertEquals(listOf(false, false), result.vehicles.map { it.viaTurnaround })

        assertEquals(1, requests.size)
        assertEquals("http", requests.single().url.protocol.name)
        assertEquals("ws.bus.go.kr", requests.single().url.host)
        assertEquals("/api/rest/arrive/getArrInfoByRouteAll", requests.single().url.encodedPath)
        assertEquals("fake-service-key", requests.single().url.parameters["serviceKey"])
        assertEquals("100100009", requests.single().url.parameters["busRouteId"])
    }

    @Test
    fun `uses turnaround bus when target arrival is missing near route start`() = runTest {
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09166</arsId>
                        <stId>111000000</stId>
                        <stNm>Start</stNm>
                        <staOrd>1</staOrd>
                    </itemList>
                    <itemList>
                        <arsId>09167</arsId>
                        <stId>111000001</stId>
                        <stNm>Second</stNm>
                        <staOrd>2</staOrd>
                    </itemList>
                    <itemList>
                        <arsId>09168</arsId>
                        <stId>111000002</stId>
                        <stNm>Target</stNm>
                        <staOrd>3</staOrd>
                        <routeType>3</routeType>
                        <arrmsg1>없음</arrmsg1>
                        <vehId1>7777</vehId1>
                        <stationNm1>Returning Bus Stop</stationNm1>
                        <sectOrd1>6</sectOrd1>
                    </itemList>
                    <itemList>
                        <arsId>09169</arsId>
                        <staOrd>10</staOrd>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
        )

        val result = store.getApproachingBuses(seoulQuery())

        assertEquals(1, result.vehicles.size)
        val bus = result.vehicles.single()
        assertEquals("7777", bus.vehicleId)
        assertEquals("Returning Bus Stop", bus.currentStopName)
        assertEquals(6, bus.currentStopOrder)
        assertEquals(7, bus.stopsAway)
        assertEquals(true, bus.viaTurnaround)
        assertEquals(null, bus.arrivalMessage)
    }

    @Test
    fun `uses turnaround bus when next target arrival is waiting to depart`() = runTest {
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09166</arsId>
                        <stId>111000000</stId>
                        <stNm>Start</stNm>
                        <staOrd>1</staOrd>
                    </itemList>
                    <itemList>
                        <arsId>09167</arsId>
                        <stId>111000001</stId>
                        <stNm>Second</stNm>
                        <staOrd>2</staOrd>
                    </itemList>
                    <itemList>
                        <arsId>09168</arsId>
                        <stId>111000002</stId>
                        <stNm>Target</stNm>
                        <staOrd>3</staOrd>
                        <routeType>3</routeType>
                        <arrmsg1>1 minute 56 seconds</arrmsg1>
                        <vehId1>1111</vehId1>
                        <stationNm1>Previous Bus Stop</stationNm1>
                        <sectOrd1>2</sectOrd1>
                        <arrmsg2>출발대기</arrmsg2>
                        <vehId2>9999</vehId2>
                        <stationNm2>Returning Bus Stop</stationNm2>
                        <sectOrd2>6</sectOrd2>
                    </itemList>
                    <itemList>
                        <arsId>09169</arsId>
                        <staOrd>10</staOrd>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
        )

        val result = store.getApproachingBuses(seoulQuery())

        assertEquals(listOf("1111", "9999"), result.vehicles.map { it.vehicleId })
        assertEquals(listOf("1 minute 56 seconds", null), result.vehicles.map { it.arrivalMessage })
        assertEquals(listOf(1, 7), result.vehicles.map { it.stopsAway })
        assertEquals(listOf(false, true), result.vehicles.map { it.viaTurnaround })
    }

    @Test
    fun `returns empty when departure waiting has no vehicle identity or station name`() = runTest {
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09168</arsId>
                        <stId>111000002</stId>
                        <stNm>Target</stNm>
                        <staOrd>3</staOrd>
                        <routeType>3</routeType>
                        <arrmsg1>출발대기</arrmsg1>
                        <sectOrd1>6</sectOrd1>
                    </itemList>
                    <itemList>
                        <arsId>09169</arsId>
                        <staOrd>10</staOrd>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
        )

        val result = store.getApproachingBuses(seoulQuery())

        assertEquals(emptyList<ApproachingBus>(), result.vehicles)
    }

    @Test
    fun `deduplicates Seoul turnaround buses by vehicle id`() = runTest {
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09168</arsId>
                        <stId>111000002</stId>
                        <stNm>Target</stNm>
                        <staOrd>3</staOrd>
                        <arrmsg1>없음</arrmsg1>
                        <vehId1>7777</vehId1>
                        <stationNm1>Returning Bus Stop</stationNm1>
                        <sectOrd1>6</sectOrd1>
                    </itemList>
                    <itemList>
                        <arsId>09169</arsId>
                        <staOrd>4</staOrd>
                        <vehId1>7777</vehId1>
                        <stationNm1>Returning Bus Stop</stationNm1>
                        <sectOrd1>6</sectOrd1>
                    </itemList>
                    <itemList>
                        <arsId>09170</arsId>
                        <staOrd>10</staOrd>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
        )

        val result = store.getApproachingBuses(seoulQuery())

        assertEquals(listOf("7777"), result.vehicles.map { it.vehicleId })
        assertEquals(listOf(7), result.vehicles.map { it.stopsAway })
        assertEquals(listOf(true), result.vehicles.map { it.viaTurnaround })
    }

    @Test
    fun `throws MissingProviderId before request when Seoul route id is absent`() {
        val requests = mutableListOf<HttpRequestData>()
        val store = createStore(
            responses = emptyList(),
            capturedRequests = requests,
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(
                    seoulQuery().copy(providerRouteIds = ProviderRouteIds()),
                )
            }
        }

        val reason = assertInstanceOf(
            BusStopDataException.Reason.MissingProviderId::class.java,
            exception.reason,
        )
        assertEquals("providerRouteIds.seoulBusRouteId", reason.fieldName)
        assertEquals(emptyList<HttpRequestData>(), requests)
    }

    @Test
    fun `throws MissingProviderId before request when Seoul stop id is absent`() {
        val requests = mutableListOf<HttpRequestData>()
        val store = createStore(
            responses = emptyList(),
            capturedRequests = requests,
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(
                    seoulQuery().copy(
                        stop = TransitStopRef(displayId = "09168"),
                    ),
                )
            }
        }

        val reason = assertInstanceOf(
            BusStopDataException.Reason.MissingProviderId::class.java,
            exception.reason,
        )
        assertEquals("stop.providerIds.seoulArsId", reason.fieldName)
        assertEquals(emptyList<HttpRequestData>(), requests)
    }

    @Test
    fun `throws StopNotOnRoute when target stop is absent from arrivals`() {
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09167</arsId>
                        <stId>111000001</stId>
                        <stNm>Other</stNm>
                        <staOrd>11</staOrd>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(seoulQuery())
            }
        }

        assertInstanceOf(BusStopDataException.Reason.StopNotOnRoute::class.java, exception.reason)
    }

    @Test
    fun `throws ApiRejected when Seoul header code is not success`() {
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    itemXml = "",
                    headerCode = "4",
                    headerMessage = "No data",
                ),
            ),
        )

        val exception = assertThrows(BusStopDataException::class.java) {
            runTest {
                store.getApproachingBuses(seoulQuery())
            }
        }

        val reason = assertInstanceOf(
            BusStopDataException.Reason.ApiRejected::class.java,
            exception.reason,
        )
        assertEquals("4", reason.code)
        assertEquals("No data", reason.providerMessage)
    }

    private fun createStore(
        responses: List<String>,
        capturedRequests: MutableList<HttpRequestData> = mutableListOf(),
    ): SeoulBusStopDataStore {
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

        return SeoulBusStopDataStore(
            serviceKey = "fake-service-key",
            httpClient = HttpClient(engine),
            nowMillis = { 1234L },
        )
    }

    private fun seoulQuery(): BusApproachQuery =
        BusApproachQuery(
            city = TransitCity(
                displayName = "Seoul",
                normalizedName = "seoul",
                providerIds = ProviderCityIds(isSeoul = true),
            ),
            routeNumber = RouteNumber("104"),
            stop = TransitStopRef(
                displayId = "09168",
                providerIds = ProviderStopIds(seoulArsId = "09168"),
            ),
            providerRouteIds = ProviderRouteIds(seoulBusRouteId = "100100009"),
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
}
