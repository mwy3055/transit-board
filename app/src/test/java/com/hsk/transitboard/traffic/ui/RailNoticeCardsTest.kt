package com.hsk.transitboard.traffic.ui

import com.hsk.transitboard.traffic.*
import com.hsk.transitboard.traffic.live.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RailNoticeCardsTest {
    private val now = requireNotNull(parseTrafficTime("20261228080400"))
    private fun leg(line: String): JourneyLeg = JourneyLeg(
        line, TransitIdentity("seoul-metro", line), line, JourneyMode.RAIL, "서울", "0",
        if (line == "2호선") "내선순환" else "진접 방면", "fixture",
        listOf(
            JourneyStop(TransitIdentity("seoulmetro-station", line + "A"), "출발역", 1),
            JourneyStop(TransitIdentity("seoulmetro-station", line + "B"), "도착역", 2),
        ),
    )
    private val journey: SavedJourney = SavedJourney("trip", "환승", listOf(leg("2호선"), leg("4호선")), 1, 0, 0)
    private val delay = "열차가 지연 운행 중입니다."

    private fun row(
        body: String = "집중 운행 시간을 연장합니다.",
        lines: String = "2호선,4호선",
        time: String = "20261228063100",
    ) = buildJsonObject {
        put("noftTtl", "운행 안내")
        put("noftCn", body)
        put("lineNmLst", lines)
        put("noftOcrnDt", time)
        put("stnSctnCdLst", "전구간")
    }

    private fun assess(vararg rows: JsonObject, trip: SavedJourney = journey): TrafficAssessment {
        val incidents = parseSeoulRailNotices(rows.toList(), trip.legs, now, "서울교통공사")
        return JourneyTrafficAssessor().assess(trip, incidents, emptyList(), now)
    }

    @Test fun historyCountsOnePublicationAcrossTransfersAndRepeatedLegs() {
        val trip = journey.copy(legs = journey.legs + leg("2호선").copy(id = "return"))
        val history = assess(row(), JsonObject(row().toList().reversed().toMap()), trip = trip).history
        assertEquals(trip.legs.map { it.id }, history.map { it.legId })
        assertEquals(listOf(history.first()), history.distinctRailNoticeCards())
    }

    @Test fun aSingleOverviewCardStillCoversBothLines() = runTest {
        val feed = SeoulRailFeed("fixture", TrafficTransport { _, _ ->
            """{"response":{"header":{"resultCode":"00"},"body":{"totalCount":1,"items":{"item":[${row(delay)}]}}}}"""
        }) { now }
        val incidents = feed.query(journey.legs).incidents
        val related = JourneyTrafficAssessor().assess(journey, incidents, emptyList(), now).related
        assertEquals(journey.legs.map { it.id }, related.map { it.legId })
        assertFalse(feed.observations.any { it.showInOverview })
        assertEquals(RailNoticeStatus.DELAY, related.distinctRailNoticeCards().single().incident.railNotice?.status)
    }

    @Test fun recoveryOnOneLineDoesNotHideDelayOnTheOther() {
        val result = assess(row(delay), row("정상 운행 중입니다.", "2호선", "20261228075000"))
        val active = result.related.distinctRailNoticeCards()
        assertEquals(listOf("2호선" to RailNoticeStatus.RESUMED, "4호선" to RailNoticeStatus.DELAY),
            active.map { it.legId to it.incident.railNotice?.status })
        val ended = result.history.distinctRailNoticeCards().single()
        assertEquals("2호선", ended.legId)
        assertEquals(IncidentState.ENDED, ended.incident.state)
    }

    @Test fun differentBodiesScopesAndReissuesRemainInPublicationOrder() {
        val history = assess(row(), row("임시 열차를 추가합니다."), row(lines = "4호선"),
            row(time = "20261228073000")).history.distinctRailNoticeCards()
        assertEquals(4, history.size)
        assertEquals(parseTrafficTime("20261228073000"), history.first().incident.reportedAtMillis)
        assertEquals("임시 열차를 추가합니다.", history[2].incident.description)
        assertEquals("4호선", history.last().legId)
    }

    @Test fun historyKeepsDifferentRecoveryStatesForTheSamePublication() {
        val history = assess(row(delay, time = "20261226063100"), row("정상 운행 중입니다.", "2호선"))
            .history.distinctRailNoticeCards()
        assertEquals(listOf(IncidentState.ENDED, IncidentState.UNKNOWN), history.map { it.incident.state })
    }

    @Test fun similarRoadReportsAreNotRailDuplicates() {
        val event = TrafficTestFixtures.event()
        val reports = listOf("first", "second").map {
            AssessedTrafficIncident(event.copy(identity = TransitIdentity("its-event", it)),
                TrafficRelevance.HISTORY, null, "지난 제보")
        }
        assertEquals(reports, reports.distinctRailNoticeCards())
    }
}
