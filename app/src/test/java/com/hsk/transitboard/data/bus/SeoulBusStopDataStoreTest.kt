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
    fun `resolves Seoul route id from route number before requesting arrivals`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <busRouteId>204000060</busRouteId>
                        <busRouteNm>104성남</busRouteNm>
                    </itemList>
                    <itemList>
                        <busRouteId>100100009</busRouteId>
                        <busRouteNm>104</busRouteNm>
                    </itemList>
                    """.trimIndent(),
                ),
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
                        <arrmsg1>3분 12초 후 도착</arrmsg1>
                        <arrmsg2>9분 01초 후 도착</arrmsg2>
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
        assertEquals(listOf("3분 12초 후 도착", "9분 01초 후 도착"), result.vehicles.map { it.arrivalMessage })
        assertEquals(listOf(192, 541), result.vehicles.map { it.estimatedArrivalSeconds })
        assertEquals(listOf(1, 3), result.vehicles.map { it.stopsAway })

        assertEquals("/api/rest/busRouteInfo/getBusRouteList", requests[0].url.encodedPath)
        assertEquals("fake-service-key", requests[0].url.parameters["serviceKey"])
        assertEquals("104", requests[0].url.parameters["strSrch"])

        assertEquals("/api/rest/arrive/getArrInfoByRouteAll", requests[1].url.encodedPath)
        assertEquals("100100009", requests[1].url.parameters["busRouteId"])
    }

    @Test
    fun `uses known Seoul route id without route lookup`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <arsId>09168</arsId>
                        <stId>111000002</stId>
                        <stNm>Target</stNm>
                        <staOrd>12</staOrd>
                        <arrmsg1>soon</arrmsg1>
                        <exps1>60</exps1>
                        <vehId1>1234</vehId1>
                        <stationNm1>Previous A</stationNm1>
                        <sectOrd1>11</sectOrd1>
                    </itemList>
                    """.trimIndent(),
                ),
            ),
            capturedRequests = requests,
        )

        val result = store.getApproachingBuses(
            seoulQuery().copy(
                providerRouteIds = ProviderRouteIds(seoulBusRouteId = "100100009"),
            ),
        )

        assertEquals("100100009", result.providerRouteId)
        assertEquals(1, requests.size)
        assertEquals("/api/rest/arrive/getArrInfoByRouteAll", requests.single().url.encodedPath)
        assertEquals("100100009", requests.single().url.parameters["busRouteId"])
    }

    @Test
    fun `throws RouteNotFound when route lookup has no exact route number match`() {
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <busRouteId>204000060</busRouteId>
                        <busRouteNm>104성남</busRouteNm>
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

        assertInstanceOf(BusStopDataException.Reason.RouteNotFound::class.java, exception.reason)
    }

    @Test
    fun `throws AmbiguousRoute when route lookup has multiple exact route ids`() {
        val store = createStore(
            responses = listOf(
                seoulResponse(
                    """
                    <itemList>
                        <busRouteId>100100009</busRouteId>
                        <busRouteNm>104</busRouteNm>
                    </itemList>
                    <itemList>
                        <busRouteId>100100010</busRouteId>
                        <busRouteNm>104</busRouteNm>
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

        val reason = assertInstanceOf(
            BusStopDataException.Reason.AmbiguousRoute::class.java,
            exception.reason,
        )
        assertEquals(listOf("100100009", "100100010"), reason.candidateRouteIds)
    }

    @Test
    fun `throws MissingProviderId before making Seoul request`() {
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

        assertInstanceOf(BusStopDataException.Reason.MissingProviderId::class.java, exception.reason)
        assertEquals(emptyList<HttpRequestData>(), requests)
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
            baseUrl = "http://example.test/api/rest",
            nowMillis = { 1234L },
        )
    }

    private fun seoulQuery(): BusApproachQuery =
        BusApproachQuery(
            city = TransitCity(
                displayName = "서울특별시",
                normalizedName = "seoul",
                providerIds = ProviderCityIds(isSeoul = true),
            ),
            routeNumber = RouteNumber("104"),
            stop = TransitStopRef(
                displayId = "09168",
                providerIds = ProviderStopIds(seoulArsId = "09168"),
            ),
        )

    private fun seoulResponse(
        itemXml: String,
        headerCode: String = "0",
        headerMessage: String = "정상적으로 처리되었습니다.",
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
