package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.traffic.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Fake HTTP transport only: no real credentials and no provider requests. */
class ItsBudgetIntegrationTest {
    private val f = TrafficTestFixtures
    private fun dir() = Files.createTempDirectory("traffic-its-integration-").toFile()
    private val emptyEvents = "<response><resultCode>0</resultCode><totalCount>0</totalCount></response>"

    @Test fun repositoryAppliesReuseAndExplicitRefreshAndKeepsKeyOutOfJournal() = runTest {
        val directory = dir()
        val policy = ItsEventRequestPolicy(directory, ItsRequestLimits(maximum = 2)) { f.now }
        var calls = 0
        val transport = TrafficTransport { url, params ->
            calls++
            assertEquals("https://openapi.its.go.kr:9443/eventInfo", url)
            assertEquals("fake-its-only", params["apiKey"])
            assertNull(params["serviceKey"])
            emptyEvents
        }
        val journey = f.journey().copy(name = "fake-private-journey-label")
        val repo = LiveTrafficRepository(TrafficCredentials(its = "fake-its-only"), transport, policy) { f.now }
        repo.query(journey)
        repo.query(journey)
        assertEquals(1, calls)
        val reused = repo.observations(journey.requestKey()).joinToString { it.title + it.detail }
        assertTrue(reused.contains("저장한 정보"))
        val savedAt = formatTrafficTimeKst(f.now)
        assertTrue(reused.contains("마지막 서버 조회 $savedAt (한국시간)"))
        assertTrue(reused.contains("$savedAt 저장본의 주변 제보를 표시해요."))
        assertTrue(reused.contains("1/2건"))
        repo.queryFresh(journey)
        repo.queryFresh(journey)
        assertEquals(2, calls)
        val limited = repo.observations(journey.requestKey()).joinToString { it.title + it.detail }
        assertTrue(limited.contains("한도 도달"))
        assertTrue(limited.contains("2/2건"))
        directory.listFiles()!!.forEach {
            val text = it.readText()
            assertFalse(text.contains("fake-its-only"))
            assertFalse(text.contains(journey.name))
            assertFalse(text.contains("apiKey"))
        }
    }

    @Test fun missingKeyDoesNotReserveAnyAttempts() = runTest {
        val directory = File(dir(), "unused")
        val repo = LiveTrafficRepository(TrafficCredentials(), TrafficTransport { _, _ -> error("no key") },
            ItsEventRequestPolicy(directory)) { f.now }
        val report = repo.query(f.journey())
        assertEquals(TrafficFetchOutcome.UNAVAILABLE, report.outcome)
        assertFalse(directory.exists())
    }

    @Test fun rotatingKeysDoesNotResetTheSharedServiceAllowance() = runTest {
        val directory = dir()
        var calls = 0
        val transport = TrafficTransport { _, _ -> calls++; emptyEvents }
        val first = LiveTrafficRepository(TrafficCredentials(its = "fake-first"), transport,
            ItsEventRequestPolicy(directory, ItsRequestLimits(maximum = 1)) { f.now }) { f.now }
        first.query(f.journey())
        val second = LiveTrafficRepository(TrafficCredentials(its = "fake-second"), transport,
            ItsEventRequestPolicy(directory, ItsRequestLimits(maximum = 1)) { f.now }) { f.now }
        second.queryFresh(f.journey())
        assertEquals(1, calls)
        assertTrue(second.observations(f.journey().requestKey()).any { it.title.contains("한도 도달") })
    }
}
