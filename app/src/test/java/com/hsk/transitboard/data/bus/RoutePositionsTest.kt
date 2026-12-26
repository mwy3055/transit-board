package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RoutePositionsTest {
    private val route = TransitRouteCandidate(
        SeoulTransitSearchRepository.SEOUL_CITY,
        TransitRouteRef(RouteNumber("104"), ProviderRouteIds(seoulBusRouteId = "seoul", gbisRouteId = "gbis")),
    )

    private fun stop(order: Int?, id: String) = TransitStopCandidate(
        route.city, TransitStopRef(id, providerIds = ProviderStopIds(seoulStationId = id)), routeOrder = order,
    )

    @Test
    fun `sequence is not the index and repeated stations need an unambiguous visit`() {
        val stops = listOf(stop(2, "A"), stop(4, "B"), stop(11, "A"))
        val markers = stops.routeMarkers(listOf(
            RouteBusPosition(11, "one", stopId = "A", atStop = true),
            RouteBusPosition(11, "one", stopId = "A", atStop = true),
            RouteBusPosition(11, "two", atStop = false),
            RouteBusPosition(null, "three", stopId = "A"),
            RouteBusPosition(3, "four"),
            RouteBusPosition(4, "five", stopId = "unknown"),
            RouteBusPosition(0, "six"),
            RouteBusPosition(null, "seven", stopId = "B"),
        ))
        assertEquals(mapOf(1 to RouteMarker(1, null), 2 to RouteMarker(2, null)), markers)
    }

    @Test
    fun `does not guess order from rows with missing or duplicate sequence`() {
        val stops = listOf(stop(null, "A"), stop(2, "B"), stop(2, "C"))
        assertEquals(stops, stops.inRouteOrder())
        assertEquals(emptyMap<Int, RouteMarker>(), stops.routeMarkers(listOf(
            RouteBusPosition(1, "A"), RouteBusPosition(2, "B"),
        )))
    }

    @Test
    fun `Seoul keeps repeated ARS and maps the bus to its incoming section even on enriched routes`() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals("seoul", request.url.parameters["busRouteId"])
            val items = when (request.url.encodedPath) {
                "/api/rest/busRouteInfo/getStaionByRoute" -> """
                    <itemList><seq>5</seq><station>1</station><arsId>01234</arsId><section>33</section></itemList>
                    <itemList><seq>1</seq><station>1</station><arsId>01234</arsId><section>0</section></itemList>
                    <itemList><seq>2</seq><station>2</station><arsId>01235</arsId><section>22</section>
                        <direction>서울역</direction><trnstnid>2</trnstnid></itemList>
                """
                "/api/rest/buspos/getBusPosByRtid" -> """
                    <itemList><vehId>21</vehId><sectOrd>4</sectOrd><sectionId>33</sectionId><stopFlag>0</stopFlag></itemList>
                    <itemList><vehId>23</vehId><sectOrd>2</sectOrd><stopFlag>1</stopFlag></itemList>
                    <itemList><vehId>24</vehId><sectOrd>1</sectOrd><isrunyn>0</isrunyn></itemList>
                    <itemList><vehId>25</vehId><sectOrd>2</sectOrd><sectionId>99</sectionId></itemList>
                """
                else -> error("Unexpected endpoint")
            }
            respond("<ServiceResult><headerCd>0</headerCd><msgBody>$items</msgBody></ServiceResult>")
        })
        val repo = CompositeTransitSearchRepository(SeoulTransitSearchRepository("test", client))
        val stops = repo.getStopsForRoute(route)
        assertEquals(listOf(1, 2, 5), stops.map { it.routeOrder })
        assertEquals("서울역", stops[1].direction)
        assertEquals(true, stops[1].isTurnaround)
        assertEquals(mapOf(1 to RouteMarker(1, true), 2 to RouteMarker(1, false)),
            stops.routeMarkers(requireNotNull(repo.getRoutePositions(route))))
    }

    @Test
    fun `GBIS uses the route feed once for all stops including two vehicles in a single segment`() = runTest {
        val route = route.copy(route = route.route.copy(providerIds = ProviderRouteIds(gbisRouteId = "G")))
        val client = HttpClient(MockEngine { request ->
            assertEquals("G", request.url.parameters["routeId"])
            val body = when (request.url.encodedPath) {
                "/6410000/busrouteservice/v2/getBusRouteStationListv2" ->
                    """"busRouteStationList":[{"stationSeq":9,"stationId":"same"},{"stationSeq":1,"stationId":"same"}]"""
                "/6410000/buslocationservice/v2/getBusLocationListv2" ->
                    """"busLocationList":[{"stationSeq":9,"stationId":"same","vehId":"a"},{"stationSeq":9,"stationId":"same","vehId":"b"}]"""
                else -> error("Unexpected endpoint")
            }
            respond("""{"response":{"msgHeader":{"resultCode":0},"msgBody":{$body}}}""")
        })
        val repo = CompositeTransitSearchRepository(FakeTransitSearchRepository(), GbisTransitSearchRepository("test", client))
        val stops = repo.getStopsForRoute(route)
        assertEquals(listOf(1, 9), stops.map { it.routeOrder })
        assertEquals(mapOf(1 to RouteMarker(2, null)), stops.routeMarkers(requireNotNull(repo.getRoutePositions(route))))
    }

    @Test
    fun `when Seoul position access is unavailable use only identified running vehicles from route arrivals`() = runTest {
        var locationCalls = 0
        val client = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/rest/buspos/getBusPosByRtid" -> {
                    locationCalls++
                    respond("<ServiceResult><headerCd>7</headerCd></ServiceResult>")
                }
                "/api/rest/arrive/getArrInfoByRouteAll" -> respond("""
                    <ServiceResult><headerCd>0</headerCd><msgBody>
                        <itemList><vehId1>11</vehId1><arrmsg1>3분 후</arrmsg1><sectOrd1>2</sectOrd1>
                            <vehId2>0</vehId2><arrmsg2>없음</arrmsg2><sectOrd2>5</sectOrd2></itemList>
                        <itemList><vehId1>11</vehId1><arrmsg1>7분 후</arrmsg1><sectOrd1>2</sectOrd1>
                            <vehId2>17</vehId2><arrmsg2>출발대기</arrmsg2><sectOrd2>1</sectOrd2></itemList>
                    </msgBody></ServiceResult>
                """.trimIndent())
                else -> error("Unexpected endpoint")
            }
        })
        val source = SeoulTransitSearchRepository("test", client)
        repeat(2) {
            assertEquals(listOf(RouteBusPosition(2, "11", fromArrival = true)), source.getRoutePositions(route))
        }
        assertEquals(1, locationCalls)
    }

    @Test
    fun `TAGO uses city and route identifiers and accepts single item responses`() = runTest {
        val route = route.copy(city = TagoTransitSearchRepository.INCHEON_CITY,
            route = route.route.copy(providerIds = ProviderRouteIds(tagoRouteId = "I")))
        val client = HttpClient(MockEngine { request ->
            assertEquals("I", request.url.parameters["routeId"])
            assertEquals("23", request.url.parameters["cityCode"])
            val body = when (request.url.encodedPath) {
                "/1613000/BusRouteInfoInqireService/getRouteAcctoThrghSttnList" ->
                    """[{"nodeid":"X","nodeord":3},{"nodeid":"Y","nodeord":7}]"""
                "/1613000/BusLcInfoInqireService/getRouteAcctoBusLcList" ->
                    """{"nodeid":"Y","nodeord":"7","vehicleno":"test"}"""
                else -> error("Unexpected endpoint")
            }
            respond("""{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":$body}}}}""")
        })
        val repo = CompositeTransitSearchRepository(FakeTransitSearchRepository(),
            incheonRepository = TagoTransitSearchRepository("test", httpClient = client))
        assertEquals(mapOf(1 to RouteMarker(1, null)),
            repo.getStopsForRoute(route).routeMarkers(requireNotNull(repo.getRoutePositions(route))))
        assertNull(FakeTransitSearchRepository().getRoutePositions(route))
    }
}
