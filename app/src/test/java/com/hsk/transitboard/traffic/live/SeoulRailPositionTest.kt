package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.traffic.*
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SeoulRailPositionTest {
    private val catalogue = LiveJourneyCatalogue(
        TrafficCredentials(), TrafficTransport { _, _ -> error("Rail routes are local") },
        File("src/main/assets/traffic/rail-catalogue-usecase-v1.json").readText(),
    )

    private suspend fun leg(line: String, direction: String, from: String, to: String): JourneyLeg {
        val route = catalogue.search(JourneyMode.RAIL, line).single { it.label == line && it.direction == direction }
        return route.selectLeg(route.stops.single { it.name == from }.order, route.stops.single { it.name == to }.order)
    }

    private fun train(number: Int, station: String, time: String, direction: String = "1", line: String = "4호선") =
        """{"subwayNm":"$line","trainNo":"$number","statnNm":"$station","updnLine":"$direction","recptnDt":"2026-12-28 $time"}"""

    private suspend fun positions(legs: List<JourneyLeg>, vararg rows: String): List<SourceObservation> {
        val feed = SeoulRailFeed(key = "", subwayKey = "fixture", transport = TrafficTransport { _, _ ->
            """{"errorMessage":{"code":"INFO-000","total":${rows.size}},"realtimePositionList":[${rows.joinToString()}]}"""
        }) { parseTrafficTime("20261228080400")!! }
        feed.query(legs)
        return feed.observations.filterNot { it.showInOverview }
    }

    @Test fun stationOrderWinsOverReceiptAndResponseOrder() = runTest {
        val outbound = leg("4호선", "1", "성신여대입구", "동대문역사문화공원")
        val detail = positions(listOf(outbound),
            train(1, "혜화", "08:03:40"),
            train(2, "동대문역사문화공원", "08:03:10"),
            train(3, "성신여대입구", "08:03:20"),
            train(4, "동대문", "08:03:50"),
        ).single()
        assertEquals("이용 구간 열차 위치 4건 · 성신여대입구, 혜화, 동대문, 동대문역사문화공원", detail.detail)
        assertEquals(parseTrafficTime("20261228080310"), detail.updatedAtMillis)
    }

    @Test fun eachDirectionKeepsItsOwnStopOrderAndCountsEachTrainOnce() = runTest {
        val outbound = leg("4호선", "1", "혜화", "동대문역사문화공원")
        val inbound = leg("4호선", "0", "동대문역사문화공원", "혜화")
        val details = positions(listOf(outbound, inbound),
            train(1, "동대문", "08:03:55"), train(2, "혜화역(대학로)", "08:03:05"),
            train(3, "동대문", "08:03:35"), train(3, "혜화", "08:03:15"),
            train(4, "혜화", "08:03:55", "0"), train(5, "동대문역사문화공원", "08:03:10", "0"),
            train(6, "한성대입구", "08:03:00"), train(7, "동대문", "08:00:59"),
        )
        assertEquals(listOf(
            "이용 구간 열차 위치 3건 · 혜화역(대학로), 동대문, 동대문",
            "이용 구간 열차 위치 2건 · 동대문역사문화공원, 혜화",
        ), details.map { it.detail })
    }

    @Test fun circularLineFollowsTheSelectedLegAcrossTheCatalogueBoundary() = runTest {
        val loop = leg("2호선", "1", "문래", "구로디지털단지")
        val detail = positions(listOf(loop),
            train(1, "대림", "08:03:30", line = "2호선"),
            train(2, "구로디지털단지", "08:03:30", line = "2호선"),
            train(3, "문래", "08:03:30", line = "2호선"),
            train(4, "신도림", "08:03:30", line = "2호선"),
        ).single()
        assertEquals("이용 구간 열차 위치 4건 · 문래, 신도림, 대림, 구로디지털단지", detail.detail)
    }
}
