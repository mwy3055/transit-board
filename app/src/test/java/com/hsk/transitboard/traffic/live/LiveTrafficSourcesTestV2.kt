package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.traffic.*
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class LiveTrafficSourcesTest {
    private fun railJson() = File("src/main/assets/traffic/rail-catalogue-20260711.json").readText()
    private val now = parseTrafficTime("20261031230000")!!
    private val emptyNotices = """{"response":{"header":{"resultCode":"00"},"body":{"items":"","totalCount":0}}}"""
    private fun bus() = JourneyLinePattern(TransitIdentity("seoul-bus","100100073"),"470",JourneyMode.BUS,"서울","ordered","운행 순서","test",
        listOf(JourneyStop(TransitIdentity("stop","a"),"A",1,TrafficPoint(37.53,127.0)),
            JourneyStop(TransitIdentity("stop","b"),"B",2,TrafficPoint(37.54,127.0)))).selectLeg(1,2)
    private fun journey(leg: JourneyLeg) = SavedJourney("test","공개 예제",listOf(leg),1,0,0)
    private fun catalogue() = LiveJourneyCatalogue(TrafficCredentials(),TrafficTransport { _,_ -> error("network") },railJson())

    @Test fun missingKeysNeverRequestOrClaimNormalOperation() = runTest {
        var calls=0
        val transport=TrafficTransport { _,_ -> calls++; error("must not request") }
        val catalogue=LiveJourneyCatalogue(TrafficCredentials(),transport,railJson())
        assertTrue(catalogue.searchIn("서울",JourneyMode.BUS,"470").messages.single().contains("설정"))
        val rail=catalogue.search(JourneyMode.RAIL,"신분당선").first().selectLeg(1,16)
        val report=LiveTrafficRepository(TrafficCredentials(),transport) { now }.query(journey(rail))
        assertEquals(TrafficFetchOutcome.UNAVAILABLE,report.outcome)
        assertTrue(report.assessment.related.isEmpty()); assertEquals(0,calls)
    }
    @Test fun officialRailOrderHandlesMixedCodesAndMissingK268() = runTest {
        val shin=catalogue().search(JourneyMode.RAIL,"신분당선")
        assertEquals(listOf("신사","논현","신논현","강남"),shin.first().stops.take(4).map { it.name })
        assertEquals(16,shin.first().stops.size)
        assertEquals(shin.first().stops.map { it.identity }.reversed(),shin.last().stops.map { it.identity })
        val suin=catalogue().search(JourneyMode.RAIL,"수인분당선").first()
        assertEquals(63,suin.stops.size); assertFalse(suin.stops.any { it.identity.value.endsWith("K268") })
        assertEquals("인천",suin.stops.last().name)
    }
    @Test fun seoulKeepsVirtualStopsAndLoopOccurrencesAndUsesOnlyItsOwnKey() = runTest {
        val calls=mutableListOf<Pair<String,Map<String,String>>>()
        val transport=TrafficTransport { url,params ->
            calls+=url to params
            if(url.endsWith("getBusRouteList")) """<ServiceResult><headerCd>0</headerCd><itemList><busRouteId>100100073</busRouteId><busRouteNm>470</busRouteNm></itemList></ServiceResult>"""
            else """<ServiceResult><headerCd>0</headerCd>
                <itemList><seq>1</seq><station>a</station><stationNm>A</stationNm><stationNo>11111</stationNo></itemList>
                <itemList><seq>2</seq><station>v</station><stationNm>가상</stationNm><stationNo>미정차</stationNo></itemList>
                <itemList><seq>3</seq><station>b</station><stationNm>B</stationNm><stationNo>22222</stationNo></itemList>
                <itemList><seq>4</seq><station>a</station><stationNm>A</stationNm><stationNo>11111</stationNo></itemList></ServiceResult>"""
        }
        val result=LiveJourneyCatalogue(TrafficCredentials(seoulBus="bus-only",publicData="public-only"),transport,railJson())
            .searchIn("서울",JourneyMode.BUS,"470")
        val p=result.patterns.single()
        assertEquals(4,p.stops.size); assertEquals(3,p.boardingChoices().size)
        assertEquals("A · 2번째 방문",p.stopChoiceLabel(p.stops.last()))
        assertEquals(4,p.selectLeg(1,4).stops.size)
        assertTrue(calls.all { it.first.startsWith("http://ws.bus.go.kr/") && it.second["serviceKey"]=="bus-only" })
    }
    @Test fun tagoTruncationIsReportedWithoutOfferingAnIncompleteRoute() = runTest {
        val transport=TrafficTransport { url,_ ->
            if(url.endsWith("getRouteNoList")) """{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":{"routeid":"ICB165000466","routeno":"8"}},"totalCount":1}}}"""
            else """{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":[{"nodeid":"a","nodenm":"A","nodeord":1},{"nodeid":"b","nodenm":"B","nodeord":2}]},"totalCount":300}}}"""
        }
        val result=LiveJourneyCatalogue(TrafficCredentials(publicData="public-only"),transport,railJson()).searchIn("인천",JourneyMode.BUS,"8")
        assertTrue(result.patterns.isEmpty()); assertTrue(result.messages.isNotEmpty())
    }
    @Test fun cancellationPropagates() = runTest {
        val c=LiveJourneyCatalogue(TrafficCredentials(seoulBus="bus-only"),TrafficTransport { _,_ -> throw CancellationException() },railJson())
        assertThrows<CancellationException> { c.searchIn("서울",JourneyMode.BUS,"470") }
    }
    private fun event(end: String="") = """<response><header><resultCode>0</resultCode></header><body><totalCount>1</totalCount><items><item>
        <eventType>공사</eventType><startDate>20261031220000</startDate><coordX>127.0</coordX><coordY>37.53</coordY>
        <linkId>1020038600</linkId><roadName>공개 도로</roadName><message>통제 제보</message><endDate>""" + end + "</endDate></item></items></body></response>"
    @Test fun itsMissingEndCannotProveCurrentOrElevatedRoadMatch() = runTest {
        val feed=ItsIncidentFeed("its-only",TrafficTransport { url,params ->
            assertEquals("https://openapi.its.go.kr:9443/eventInfo",url)
            assertEquals("its-only",params["apiKey"]); assertNull(params["serviceKey"]); event()
        }) { now }
        val result=feed.query(listOf(bus()))
        assertNull(result.incidents.single().road); assertEquals(IncidentState.UNKNOWN,result.incidents.single().state)
        val assessed=JourneyTrafficAssessor().assess(journey(bus()),result.incidents,result.roads,now)
        assertTrue(assessed.related.isEmpty()); assertEquals(1,assessed.history.size)
    }
    @Test fun itsExplicitIntervalOnlyBecomesNearbyWithoutRoadEvidence() = runTest {
        val result=ItsIncidentFeed("its-only",TrafficTransport { _,_ -> event("20261101020000") }) { now }.query(listOf(bus()))
        val assessed=JourneyTrafficAssessor().assess(journey(bus()),result.incidents,result.roads,now)
        assertEquals(1,assessed.nearby.size); assertTrue(assessed.related.isEmpty())
    }
    @Test fun itsErrorsAndTruncationAreNotEmptySuccess() = runTest {
        for(body in listOf("<response><resultCode>1</resultCode></response>",event().replace("<totalCount>1","<totalCount>2"))) {
            val feed=ItsIncidentFeed("key",TrafficTransport { _,_ -> body }) { now }
            assertThrows<IllegalStateException> { feed.query(listOf(bus())) }
        }
    }
    @Test fun railInfo000IsSuccessfulAndOnlyFreshSelectedDirectionCounts() = runTest {
        val rail=catalogue().search(JourneyMode.RAIL,"신분당선").first().selectLeg(1,16)
        val transport=TrafficTransport { url,params ->
            assertTrue(params.isEmpty())
            if(url.contains("getNtceList")) emptyNotices
            else """{"errorMessage":{"code":"INFO-000","total":3},"realtimePositionList":[
                {"subwayNm":"신분당선","trainNo":"1","statnNm":"강남","updnLine":"1","recptnDt":"2026-10-31 22:59:00"},
                {"subwayNm":"신분당선","trainNo":"2","statnNm":"강남","updnLine":"0","recptnDt":"2026-10-31 22:59:00"},
                {"subwayNm":"신분당선","trainNo":"3","statnNm":"강남","updnLine":"1","recptnDt":"2026-10-31 20:00:00"}]}"""
        }
        val feed=SeoulRailFeed("rail-only",transport, subwayKey = "subway-only") { now }; feed.query(listOf(rail))
        assertTrue(feed.observations.any { it.detail.contains("열차 위치 1건") })
    }
    @Test fun freshRailNoticeWithNullEndStaysUnconfirmed() = runTest {
        val rail=catalogue().search(JourneyMode.RAIL,"신분당선").first().selectLeg(1,16)
        val transport=TrafficTransport { url,_ ->
            if(url.contains("getNtceList")) """{"response":{"header":{"resultCode":"00"},"body":{"totalCount":1,"items":{"item":{
                "noftTtl":"운행 안내","noftCn":"공개 안내","noftOcrnDt":"2026-10-31T22:50:00","lineNmLst":"신분당선","xcseSitnEndDt":null}}}}}"""
            else """{"errorMessage":{"code":"INFO-000","total":0},"realtimePositionList":[]}"""
        }
        val result=SeoulRailFeed("rail-only",transport, subwayKey = "subway-only") { now }.query(listOf(rail))
        assertEquals(IncidentState.UNKNOWN,result.incidents.single().state)
        assertTrue(JourneyTrafficAssessor().assess(journey(rail),result.incidents,emptyList(),now).related.isEmpty())
    }
    @Test fun strictTimeParsingRejectsInvalidDatesAndTrailingText() {
        assertNull(parseTrafficTime("20260230000000")); assertNull(parseTrafficTime("20261031230000garbage"))
        assertEquals(now,parseTrafficTime("2026-10-31T23:00:00"))
    }
    @Test fun doctypeIsRejectedBeforeParsing() {
        assertThrows<IllegalArgumentException> { xml("""<!DOCTYPE x [<!ENTITY a SYSTEM "file:///no-access">]><x>&a;</x>""") }
    }
}
