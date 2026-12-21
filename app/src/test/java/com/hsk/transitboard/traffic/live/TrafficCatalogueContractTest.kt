package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.traffic.*
import java.io.File
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrafficCatalogueContractTest {
    private fun fixture(name: String) = javaClass.getResource("/traffic-live/" + name)!!.readText()
    private fun rail() = File("src/main/assets/traffic/rail-catalogue-20260711.json").readText()
    @Test fun tlsFailureExplainsConnectionProblemWithoutExposingUrlOrKey() = runTest {
        val repository = LiveJourneyCatalogue(TrafficCredentials(seoulBus="fixture"), TrafficTransport { _,_ ->
            throw SSLHandshakeException("https://example.invalid/?serviceKey=do-not-expose")
        },rail())
        val result = repository.searchIn("서울",JourneyMode.BUS,"470")
        assertTrue(result.messages.single().contains("보안 연결"))
        assertFalse(result.messages.single().contains("do-not-expose"))
        assertFalse(result.messages.single().contains("https://"))
    }
    @Test fun gbisNonstoppingPointsStayInSequenceButAreNotBoardingChoices() = runTest {
        val repository = LiveJourneyCatalogue(TrafficCredentials(publicData="fixture"), TrafficTransport { url,_ ->
            fixture(if(url.endsWith("getBusRouteListv2")) "gbis-route-1000.json" else "gbis-stations-1000.json")
        },rail())
        val pattern = repository.searchIn("경기",JourneyMode.BUS,"1000").patterns.first()
        assertEquals(55,pattern.stops.size); assertEquals(40,pattern.boardingChoices().size)
        assertTrue(pattern.boardingChoices().none { it.name.endsWith("(경유)") })
        val virtual = pattern.stops.first { !it.boardingAllowed }
        assertThrows(IllegalArgumentException::class.java) {
            pattern.selectLeg(virtual.order,pattern.boardingChoices().last().order)
        }
    }
    @Test fun exactIncheonMatchDoesNotWarnThat49PartialMatchesWereTruncated() = runTest {
        val repository = LiveJourneyCatalogue(TrafficCredentials(publicData="fixture"), TrafficTransport { url,_ ->
            fixture(if(url.endsWith("getRouteNoList")) "incheon-route-8.json" else "incheon-stations-8.json")
        },rail())
        val result = repository.searchIn("인천",JourneyMode.BUS,"8")
        assertTrue(result.messages.isEmpty())
        val p = result.patterns.single()
        assertEquals("ICB365000012",p.line.value); assertEquals(159,p.stops.size)
    }
    @Test fun nonstoppingLabelsRequireExplicitMarkerRatherThanNameSubstring() {
        assertTrue(labelledBoardingStop("경유주유소"))
        assertFalse(labelledBoardingStop("사천교(경유)"))
        assertFalse(labelledBoardingStop("가상정류장"))
    }
}
