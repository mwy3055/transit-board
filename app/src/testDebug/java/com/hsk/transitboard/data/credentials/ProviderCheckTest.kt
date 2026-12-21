package com.hsk.transitboard.data.credentials

import com.hsk.transitboard.traffic.live.TrafficCredentials
import com.hsk.transitboard.traffic.live.TrafficTransport
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProviderCheckTest {
    private val keys = TrafficCredentials("unused", "bus-test", "notice-test", "its-test", "subway-test")
    private val dir = Files.createTempDirectory("transit-public-check-").toFile()

    private fun fixture(name: String) = requireNotNull(javaClass.getResource("/$name")).readText()

    @Test fun oneRequestPerEndpointWithItsOwnCredential() = runTest {
        for (probe in ProviderCheck.entries) {
            var calls = 0
            val client = TrafficTransport { url, params ->
                calls++
                when (probe) {
                    ProviderCheck.GBIS -> {
                        assertEquals("https://apis.data.go.kr/6410000/busrouteservice/v2/getBusRouteListv2", url)
                        assertEquals(mapOf("keyword" to "1000", "serviceKey" to "bus-test", "format" to "json"), params)
                        fixture("traffic-live/gbis-route-1000.json")
                    }
                    ProviderCheck.TAGO -> {
                        assertEquals("https://apis.data.go.kr/1613000/BusRouteInfoInqireService/getRouteNoList", url)
                        assertEquals("bus-test", params["serviceKey"])
                        assertEquals("23", params["cityCode"])
                        assertEquals("8", params["routeNo"])
                        fixture("traffic-live/incheon-route-8.json")
                    }
                    ProviderCheck.NOTICES -> {
                        assertEquals("http://openapi.seoul.go.kr:8088/notice-test/json/getNtceList/1/1000/", url)
                        assertTrue(params.isEmpty())
                        val notices = List(1000) { "{}" }.joinToString(",")
                        """{"response":{"header":{"resultCode":"00"},"body":{"totalCount":1316,"items":{"item":[$notices]}}}}"""
                    }
                    ProviderCheck.SUBWAY -> {
                        assertEquals("http://swopenapi.seoul.go.kr/api/subway/subway-test/json/realtimePosition/0/1000/2%ED%98%B8%EC%84%A0", url)
                        assertTrue(params.isEmpty())
                        val positions = (1..33).joinToString(",") { train ->
                            """{"subwayNm":"2호선","recptnDt":"2026-01-01 09:00:00","trainNo":"$train"}"""
                        }
                        """{"errorMessage":{"code":"INFO-000"},"realtimePositionList":[$positions]}"""
                    }
                    ProviderCheck.ITS -> {
                        assertEquals("https://openapi.its.go.kr:9443/eventInfo", url)
                        assertEquals("its-test", params["apiKey"])
                        "<response><resultCode>0</resultCode><totalCount>0</totalCount></response>"
                    }
                }
            }
            val expected = when (probe) {
                ProviderCheck.GBIS -> "ok_code_0_rows_5_exact_4"
                ProviderCheck.TAGO -> "ok_code_00_rows_49_exact_1"
                ProviderCheck.NOTICES -> "ok_code_00_first_1000_total_1316"
                ProviderCheck.SUBWAY -> "ok_code_INFO-000_rows_33_trains_33"
                ProviderCheck.ITS -> "ok_code_0_incidents_0_used_1"
            }
            assertEquals(expected, probe.run(keys, client, dir))
            if (probe == ProviderCheck.ITS) {
                assertEquals("no_live_result_REUSED", probe.run(keys, client, dir))
            }
            assertEquals(1, calls)
        }
    }

    @Test fun missingKeysDoNotTriggerRequestsOrCrossProviderFallback() = runTest {
        val client = TrafficTransport { _, _ -> throw AssertionError("Unexpected request") }
        for (probe in ProviderCheck.entries) {
            assertEquals("missing", probe.run(TrafficCredentials(seoulBus = "bus"), client, dir))
        }
    }

    @Test fun rejectsFailureInsideSuccessfulHttpResponseAndRedactsErrors() = runTest {
        val denied = TrafficTransport { _, _ -> """{"errorMessage":{"code":"ERROR-100"}}""" }
        assertEquals("api_rejected", ProviderCheck.SUBWAY.run(keys, denied, dir))
        val failed = TrafficTransport { url, _ -> throw java.io.IOException(url) }
        assertEquals("network_error", ProviderCheck.NOTICES.run(keys, failed, dir))
        val malformed = TrafficTransport { _, _ -> "not a valid response" }
        assertEquals("response_error", ProviderCheck.GBIS.run(keys, malformed, dir))
    }
}
