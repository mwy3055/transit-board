package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.traffic.*
import java.io.File
import java.net.URI
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SeoulCredentialIsolationTest {
    private val emptyNotices = """{"response":{"header":{"resultCode":"00"},"body":{"items":"","totalCount":0}}}"""
    private val emptyPositions = """{"errorMessage":{"code":"INFO-000","total":0},"realtimePositionList":[]}"""
    private suspend fun journey(): SavedJourney {
        val catalogue = LiveJourneyCatalogue(TrafficCredentials(), TrafficTransport { _,_ -> error("unused") },
            File("src/main/assets/traffic/rail-catalogue-20260711.json").readText())
        return SavedJourney("test","공개 예제",listOf(catalogue.search(JourneyMode.RAIL,"신분당선").first().selectLeg(1,16)),1,0,0)
    }
    @Test fun generalKeyNeverFallsBackToRealtimeSubwayHost() = runTest {
        val calls = mutableListOf<String>()
        val repository = LiveTrafficRepository(TrafficCredentials(seoulOpenData="ordinary_marker"), TrafficTransport { url,_ ->
            calls += url; assertEquals("openapi.seoul.go.kr",URI(url).host.lowercase()); emptyNotices
        })
        val report = repository.query(journey())
        assertEquals(1,calls.size); assertEquals(TrafficFetchOutcome.PARTIAL,report.outcome)
        assertTrue(repository.observations(report.requestKey).any { it.title == "열차 위치 · 설정 필요" })
    }
    @Test fun realtimeSubwayKeyNeverFallsBackToGeneralOpenDataHost() = runTest {
        val calls = mutableListOf<String>()
        val repository = LiveTrafficRepository(TrafficCredentials(seoulSubway="subway_marker"), TrafficTransport { url,_ ->
            calls += url; assertEquals("swopenapi.seoul.go.kr",URI(url).host.lowercase()); emptyPositions
        })
        val report = repository.query(journey())
        assertEquals(1,calls.size); assertEquals(TrafficFetchOutcome.PARTIAL,report.outcome)
        assertTrue(repository.observations(report.requestKey).any { it.title == "운행 공지 · 설정 필요" })
    }
    @Test fun everyRailEndpointUsesOnlyItsOwnCredential() = runTest {
        val calls = mutableListOf<String>()
        val repository = LiveTrafficRepository(TrafficCredentials(seoulBus="bus_marker",publicData="public_marker",
            seoulOpenData="ordinary_marker",seoulSubway="subway_marker",its="its_marker"),TrafficTransport { url,params ->
            calls += url; assertTrue(params.isEmpty())
            assertFalse(url.contains("bus_marker") || url.contains("public_marker") || url.contains("its_marker"))
            if (URI(url).host.lowercase() == "openapi.seoul.go.kr") {
                assertTrue(url.contains("ordinary_marker")); assertFalse(url.contains("subway_marker")); emptyNotices
            } else {
                assertTrue(url.contains("subway_marker")); assertFalse(url.contains("ordinary_marker")); emptyPositions
            }
        })
        assertEquals(TrafficFetchOutcome.PARTIAL,repository.query(journey()).outcome)
        assertEquals(2,calls.size)
    }
}
