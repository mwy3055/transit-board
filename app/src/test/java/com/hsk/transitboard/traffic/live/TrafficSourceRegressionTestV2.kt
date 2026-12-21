package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.traffic.*
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrafficSourceRegressionTest {
    private val now = parseTrafficTime("20261031230000")!!
    private val emptyNotices = """{"response":{"header":{"resultCode":"00"},"body":{"items":"","totalCount":0}}}"""
    private val emptyPositions = """{"errorMessage":{"code":"INFO-000","total":0},"realtimePositionList":[]}"""
    private suspend fun rail(): JourneyLeg {
        val catalogue = LiveJourneyCatalogue(TrafficCredentials(), TrafficTransport { _,_ -> error("unused") },
            File("src/main/assets/traffic/rail-catalogue-20260711.json").readText())
        return catalogue.search(JourneyMode.RAIL,"신분당선").first().selectLeg(1,16)
    }
    @Test fun latestRecordOfSameTrainDeterminesItsDirection() = runTest {
        val feed = SeoulRailFeed(key = "rail-key", subwayKey = "subway-key", transport = TrafficTransport { url,_ ->
            if (url.contains("getNtceList")) emptyNotices else
                """{"errorMessage":{"code":"INFO-000","total":3},"realtimePositionList":[
                {"subwayNm":"신분당선","trainNo":"1","statnNm":"강남","updnLine":"1","recptnDt":"2026-10-31 22:59:00"},
                {"subwayNm":"신분당선","trainNo":"1","statnNm":"강남","updnLine":"0","recptnDt":"2026-10-31 22:59:30"},
                {"subwayNm":"신분당선","trainNo":"2","statnNm":"강남","updnLine":"1","recptnDt":"2026-10-31 22:59:30"}]}"""
        }) { now }
        feed.query(listOf(rail()))
        assertTrue(feed.observations.any { it.detail.contains("열차 위치 1건") })
    }
    @Test fun failedRefreshPreservesDetailsOfSuccessfulSnapshot() = runTest {
        var fail = false
        val repository = LiveTrafficRepository(TrafficCredentials(seoulOpenData="rail-key",seoulSubway="subway-key"), TrafficTransport { url,_ ->
            if (fail) error("simulated failure")
            if (url.contains("getNtceList")) emptyNotices else emptyPositions
        }) { now }
        val selected = SavedJourney("test","공개 예제",listOf(rail()),1,0,0)
        val first = repository.query(selected)
        val before = repository.observations(first.requestKey)
        assertTrue(before.isNotEmpty())
        fail = true
        assertEquals(TrafficFetchOutcome.FAILED,repository.query(selected).outcome)
        assertEquals(before,repository.observations(first.requestKey))
    }
    @Test fun repeatedNoticePagesAreReportedAsFailureRatherThanCompleteCoverage() = runTest {
        val item = """{"noftTtl":"공개 안내","noftCn":"상태 미확인","lineNmLst":"신분당선","noftOcrnDt":"2026-10-31T22:50:00"}"""
        val payload = """{"response":{"header":{"resultCode":"00"},"body":{"totalCount":2000,"items":{"item":[""" +
            List(1000) { item }.joinToString(",") + "]}}}}"
        var calls = 0
        val feed = SeoulRailFeed(key = "rail-key", subwayKey = "subway-key", transport = TrafficTransport { url,_ ->
            if (url.contains("getNtceList")) { calls++; check(calls <= 3); payload } else emptyPositions
        }) { now }
        val result = feed.query(listOf(rail()))
        assertEquals(2,calls)
        assertTrue(result.incidents.isEmpty())
        assertTrue(feed.observations.any { it.title.contains("공지 조회 실패") })
    }
}
