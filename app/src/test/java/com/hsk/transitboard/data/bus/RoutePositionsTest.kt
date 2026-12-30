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

    private fun assertProjected(index: Int, fraction: Double, actual: RoutePoint) {
        assertEquals(index, actual.index)
        assertEquals(fraction, actual.fraction, 1e-10)
    }

    @Test
    fun `only identical progress in the same section combines buses before pixel rounding`() {
        val stops = listOf(stop(1, "A"), stop(2, "B"), stop(3, "C"))
        val markers = stops.routeMarkers(listOf(
            RouteBusPosition(2, "a", sectionProgress = .46),
            RouteBusPosition(2, "b", sectionProgress = .46),
            RouteBusPosition(2, "c", sectionProgress = .460000001),
            RouteBusPosition(2, "d", sectionProgress = .999999999),
            RouteBusPosition(2, "e", atStop = true),
            RouteBusPosition(3, "f", sectionProgress = .46),
        ))
        assertEquals(mapOf(
            RoutePoint(0, .46) to 2,
            RoutePoint(0, .460000001) to 1,
            RoutePoint(0, .999999999) to 1,
            RoutePoint(1) to 1,
            RoutePoint(1, .46) to 1,
        ), markers.mapValues { it.value.count })
    }

    @Test
    fun `Seoul uses measured progress in the incoming section and preserves distinct buses`() = runTest {
        val client = HttpClient(MockEngine {
            respond("""
                <ServiceResult><headerCd>0</headerCd><msgBody>
                    <itemList><vehId>1</vehId><sectionId>B</sectionId><sectOrd>1</sectOrd><stopFlag>0</stopFlag>
                        <sectDist>0.36</sectDist><fullSectDist>0.48</fullSectDist></itemList>
                    <itemList><vehId>2</vehId><sectionId>B</sectionId><stopFlag>0</stopFlag>
                        <sectDist>0.12</sectDist><fullSectDist>0.48</fullSectDist>
                        <gpsY>37.003</gpsY><gpsX>127</gpsX></itemList>
                    <itemList><vehId>3</vehId><sectionId>B</sectionId><stopFlag>1</stopFlag>
                        <sectDist>0.12</sectDist><fullSectDist>0.48</fullSectDist></itemList>
                    <itemList><vehId>4</vehId><sectionId>B</sectionId><stopFlag>0</stopFlag>
                        <sectDist>0.12</sectDist><fullSectDist>0.48</fullSectDist></itemList>
                    <itemList><vehId>1</vehId><sectionId>B</sectionId><stopFlag>0</stopFlag>
                        <sectDist>0.24</sectDist><fullSectDist>0.48</fullSectDist></itemList>
                </msgBody></ServiceResult>
            """.trimIndent())
        })
        val stops = listOf(
            stop(1, "A").copy(stopLocation = GeoCoordinate(37.0, 127.0)),
            stop(2, "B").copy(sectionId = "B", stopLocation = GeoCoordinate(37.004, 127.0)),
        )
        val source = SeoulTransitSearchRepository("test", client)
        val markers = stops.routeMarkers(requireNotNull(source.getRoutePositions(route)))
        assertEquals(listOf(RoutePoint(0, .25), RoutePoint(0, .75), RoutePoint(1)), markers.keys.toList())
        assertEquals(listOf(RouteMarker(2, false), RouteMarker(1, false), RouteMarker(1, true)), markers.values.toList())
    }

    @Test
    fun `invalid section measurements fall back to valid GPS or the reported stop`() = runTest {
        val client = HttpClient(MockEngine {
            respond("""
                <ServiceResult><headerCd>0</headerCd><msgBody>
                    <itemList><sectOrd>2</sectOrd><stopFlag>0</stopFlag><fullSectDist>0</fullSectDist>
                        <sectDist>0</sectDist><gpsX>127.001</gpsX><gpsY>37</gpsY></itemList>
                    <itemList><sectOrd>2</sectOrd><sectDist>NaN</sectDist><fullSectDist>1</fullSectDist></itemList>
                    <itemList><sectOrd>2</sectOrd><sectDist>1</sectDist><fullSectDist>Infinity</fullSectDist></itemList>
                    <itemList><sectOrd>2</sectOrd><sectDist>-1</sectDist><fullSectDist>2</fullSectDist></itemList>
                    <itemList><sectOrd>2</sectOrd><sectDist>3</sectDist><fullSectDist>2</fullSectDist></itemList>
                </msgBody></ServiceResult>
            """.trimIndent())
        })
        val source = SeoulTransitSearchRepository("test", client)
        val stops = listOf(
            stop(1, "A").copy(stopLocation = GeoCoordinate(37.0, 127.0)),
            stop(2, "B").copy(stopLocation = GeoCoordinate(37.0, 127.005)),
        )
        val positions = requireNotNull(source.getRoutePositions(route))
        positions.forEach { assertNull(it.sectionProgress) }
        val markers = stops.routeMarkers(positions)
        assertProjected(0, .2, markers.keys.first())
        assertEquals(RoutePoint(1), markers.keys.last())
        assertEquals(listOf(RouteMarker(1, false), RouteMarker(4, null)), markers.values.toList())
    }

    @Test
    fun `section boundaries are canonical and skipped stops do not invent a segment`() {
        val stops = listOf(stop(1, "A"), stop(2, "B"), stop(5, "C"))
        val markers = stops.routeMarkers(listOf(
            RouteBusPosition(2, "depart", sectionProgress = 0.0),
            RouteBusPosition(2, "arrive", sectionProgress = 1.0),
            RouteBusPosition(2, "estimate", fromArrival = true, sectionProgress = 0.8),
            RouteBusPosition(1, "first", sectionProgress = 0.7),
            RouteBusPosition(5, "gap", sectionProgress = 0.3),
        ))
        assertEquals(mapOf(
            RoutePoint(0) to RouteMarker(2, null),
            RoutePoint(1) to RouteMarker(2, null),
            RoutePoint(2) to RouteMarker(1, null),
        ), markers)
    }

    @Test
    fun `GPS projections stay distinct even when both round to the same float`() {
        val stops = listOf(
            stop(1, "A").copy(stopLocation = GeoCoordinate(37.0, 127.0)),
            stop(2, "B").copy(stopLocation = GeoCoordinate(37.004, 127.0)),
        )
        fun bus(id: String, latitude: Double) =
            RouteBusPosition(2, id, vehicleLocation = GeoCoordinate(latitude, 127.0))

        val markers = stops.routeMarkers(listOf(
            bus("a", 37.002), bus("b", 37.002), bus("c", 37.0020000001),
        ))
        assertEquals(listOf(2, 1), markers.values.map { it.count })
        assertProjected(0, .5, markers.keys.first())
        assertProjected(0, .500000025, markers.keys.last())
    }

    @Test
    fun `GPS is local to the matched visit and never extrapolates or jumps to another leg`() {
        val a = stop(1, "A").copy(stopLocation = GeoCoordinate(37.0, 127.0))
        val b = stop(2, "B").copy(stopLocation = GeoCoordinate(37.004, 127.0))
        val stops = listOf(a, b, a.copy(routeOrder = 3), b.copy(routeOrder = 4))
        val fix = GeoCoordinate(37.001, 127.0)
        val bus = RouteBusPosition(4, "one", stopId = "B", vehicleLocation = fix)
        fun point(position: RouteBusPosition) = stops.routeMarkers(listOf(position)).keys.singleOrNull()
        assertProjected(2, .25, requireNotNull(point(bus)))
        assertNull(point(bus.copy(order = null)))
        assertEquals(RoutePoint(3), point(bus.copy(atStop = true)))
        assertEquals(RoutePoint(3), point(bus.copy(vehicleLocation = GeoCoordinate(37.006, 127.0))))
        assertEquals(RoutePoint(3), point(bus.copy(vehicleLocation = GeoCoordinate(37.001, 126.0))))
        assertEquals(RoutePoint(3), point(bus.copy(vehicleLocation = null)))
        assertEquals(RoutePoint(1), point(bus.copy(order = 2))) // identical outbound and return geometry
    }

    @Test
    fun `only a credible adjacent GPS projection can move a marker away from a stop`() {
        val stops = listOf(
            stop(1, "A").copy(stopLocation = GeoCoordinate(37.0, 127.0)),
            stop(2, "B").copy(stopLocation = GeoCoordinate(37.004, 127.0)),
            stop(3, "C").copy(stopLocation = GeoCoordinate(37.004, 127.004)),
        )
        fun point(lat: Double, lon: Double): RoutePoint {
            val position = RouteBusPosition(2, "bus", vehicleLocation = GeoCoordinate(lat, lon))
            return stops.routeMarkers(listOf(position)).keys.single()
        }
        assertProjected(0, .8, point(37.0032, 127.0001))
        assertProjected(1, .25, point(37.0039, 127.001))
        assertEquals(RoutePoint(1), point(37.004, 127.0))
        val degenerate = listOf(stops[0], stops[1].copy(stopLocation = stops[0].stopLocation))
        val bus = RouteBusPosition(2, "bus", vehicleLocation = GeoCoordinate(37.001, 127.0))
        assertEquals(RoutePoint(1), degenerate.routeMarkers(listOf(bus)).keys.single())
    }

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
        assertEquals(mapOf(RoutePoint(1) to RouteMarker(1, null), RoutePoint(2) to RouteMarker(2, null)), markers)
    }

    @Test
    fun `does not guess order from rows with missing or duplicate sequence`() {
        val stops = listOf(stop(null, "A"), stop(2, "B"), stop(2, "C"))
        assertEquals(stops, stops.inRouteOrder())
        assertEquals(emptyMap<RoutePoint, RouteMarker>(), stops.routeMarkers(listOf(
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
        assertEquals(mapOf(RoutePoint(1) to RouteMarker(1, true), RoutePoint(2) to RouteMarker(1, false)),
            stops.routeMarkers(requireNotNull(repo.getRoutePositions(route))))
    }

    @Test
    fun `GBIS retains GPS after the reported stop and TAGO retains GPS before it`() = runTest {
        val gbis = GbisTransitSearchRepository("test", HttpClient(MockEngine {
            val items = if (it.url.encodedPath.endsWith("getBusRouteStationListv2")) {
                """"busRouteStationList":[
                    {"stationSeq":1,"stationId":"a","y":37,"x":127},
                    {"stationSeq":2,"stationId":"b","y":37.004,"x":127}]"""
            } else {
                """"busLocationList":[{"stationSeq":1,"stationId":"a","gpsY":37.001,"gpsX":127}]"""
            }
            respond("""{"response":{"msgHeader":{"resultCode":0},"msgBody":{$items}}}""")
        }))
        val tago = TagoTransitSearchRepository("test", httpClient = HttpClient(MockEngine {
            val items = if (it.url.encodedPath.endsWith("getRouteAcctoThrghSttnList")) {
                """[{"nodeid":"a","nodeord":1,"gpslati":37,"gpslong":127},
                    {"nodeid":"b","nodeord":2,"gpslati":37.004,"gpslong":127}]"""
            } else {
                """{"nodeid":"b","nodeord":2,"gpslati":37.003,"gpslong":127}"""
            }
            respond("""{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":$items}}}}""")
        }))
        val incheon = route.copy(city = TagoTransitSearchRepository.INCHEON_CITY,
            route = route.route.copy(providerIds = ProviderRouteIds(tagoRouteId = "I")))
        assertProjected(0, .25,
            gbis.getStopsForRoute(route).routeMarkers(requireNotNull(gbis.getRoutePositions(route))).keys.single())
        assertProjected(0, .75,
            tago.getStopsForRoute(incheon).routeMarkers(requireNotNull(tago.getRoutePositions(incheon))).keys.single())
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
        assertEquals(mapOf(RoutePoint(1) to RouteMarker(2, null)), stops.routeMarkers(requireNotNull(repo.getRoutePositions(route))))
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
        assertEquals(mapOf(RoutePoint(1) to RouteMarker(1, null)),
            repo.getStopsForRoute(route).routeMarkers(requireNotNull(repo.getRoutePositions(route))))
        assertNull(FakeTransitSearchRepository().getRoutePositions(route))
    }
}
