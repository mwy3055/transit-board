package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RemainingSeatsTest {
    private val route = TransitRouteCandidate(
        SeoulTransitSearchRepository.SEOUL_CITY,
        TransitRouteRef(RouteNumber("9900"), ProviderRouteIds(seoulBusRouteId = "route"),
            TransitRouteType(BusDataProvider.SEOUL, "6")),
    )
    private val query = BusApproachQuery(
        route.city, route.route.routeNumber, TransitStopRef("A", providerIds = ProviderStopIds(seoulArsId = "A")),
        route.route.providerIds,
    )

    @Test
    fun `GBIS preserves zero and keeps each reading with its bus after sorting by distance`() = runBlocking {
        val stops = """[{"stationId":"target","stationSeq":5}]"""
        val vehicles = """[
            {"vehId":"b","stationId":"s3","stationSeq":3,"remainSeatCnt":0},
            {"vehId":"a","stationId":"s4","stationSeq":4,"remainSeatCnt":" 12 "},
            {"stationId":"s1","stationSeq":1,"remainSeatCnt":-1},
            {"stationId":"s1","stationSeq":1,"crowded":3},
            {"stationId":"s1","stationSeq":1,"remainSeatCnt":null},
            {"stationId":"s1","stationSeq":1,"remainSeatCnt":"3.5"},
            {"stationId":"s1","stationSeq":1,"remainSeatCnt":{}}
        ]"""
        HttpClient(MockEngine { request ->
            val body = when (request.url.encodedPath.substringAfterLast('/')) {
                "getBusRouteStationListv2" -> """"busRouteStationList":$stops"""
                "getBusLocationListv2" -> """"busLocationList":$vehicles"""
                else -> error("Unexpected request")
            }
            respond("""{"response":{"msgHeader":{"resultCode":0},"msgBody":{$body}}}""")
        }).use { client ->
            val gbis = BusApproachQuery(
                TransitCity("고양시"), RouteNumber("9700"),
                TransitStopRef("target", providerIds = ProviderStopIds(gbisStationId = "target")),
                ProviderRouteIds(gbisRouteId = "route"),
            )
            val buses = GbisBusStopDataStore("test", client).getApproachingBuses(gbis).vehicles
            assertEquals(listOf("a" to 12, "b" to 0), buses.map { it.vehicleId to it.remainingSeats })
            val positions = GbisBusStopDataStore("test", client).routePositions("route")
            assertEquals(listOf(0, 12, null, null, null, null, null), positions.map { it.remainingSeats })
        }
    }

    private fun response(items: String = "", code: String = "0") =
        "<ServiceResult><headerCd>$code</headerCd><msgBody>$items</msgBody></ServiceResult>"

    private val arrivals = """
        <itemList><arsId>A</arsId><staOrd>5</staOrd><routeType>6</routeType>
            <vehId1>b</vehId1><sectOrd1>4</sectOrd1><arrmsg1>곧 도착</arrmsg1>
            <rerdie_Div1>2</rerdie_Div1><reride_Num1>0</reride_Num1><brdrde_Num1>15</brdrde_Num1>
            <vehId2>a</vehId2><sectOrd2>3</sectOrd2><arrmsg2>3분 후</arrmsg2>
            <rerdie_Div2>2</rerdie_Div2><reride_Num2>8</reride_Num2>
        </itemList>
    """

    @Test
    fun `Seoul checks the route type and both indicators and ignores crowding and passenger counts`() = runBlocking {
        suspend fun seats(items: String) = HttpClient(MockEngine { respond(response(items)) }).use { client ->
            SeoulBusStopDataStore("test", client).getApproachingBuses(query).vehicles.map { it.remainingSeats }
        }
        assertEquals(listOf(0, 8), seats(arrivals))
        assertEquals(listOf(null, null), seats(arrivals.replace("Type>6", "Type>3")))
        assertEquals(listOf(0, null), seats(arrivals.replace("Div2>2", "Div2>4")))
        assertEquals(listOf(null, null), seats(arrivals.replace("Div1>2", "Div1>0").replace("Num2>8", "Num2>-1")))
        assertEquals(listOf(null, null), seats(arrivals.replace("rerdie_Div", "other")))
    }

    @Test
    fun `turnaround vehicles keep the seats reported at their current stop`() = runBlocking {
        val items = "<itemList><arsId>A</arsId><staOrd>1</staOrd></itemList>" + arrivals.replace("arsId>A", "arsId>B")
        HttpClient(MockEngine { respond(response(items)) }).use { client ->
            val buses = SeoulBusStopDataStore("test", client).getApproachingBuses(query).vehicles
            assertEquals(listOf(true to 0, true to 8), buses.map { it.viaTurnaround to it.remainingSeats })
        }
    }

    private val positions = """
        <itemList><vehId>a</vehId><sectOrd>3</sectOrd></itemList>
        <itemList><vehId>b</vehId><sectOrd>4</sectOrd></itemList>
        <itemList><vehId>0</vehId><plainNo>a</plainNo><sectOrd>2</sectOrd></itemList>
        <itemList><vehId>c</vehId><sectOrd>3</sectOrd><isFullFlag>1</isFullFlag></itemList>
    """

    @Test
    fun `Seoul joins live seats by vehicle ID only and drops stale seats on a failed refresh`() = runBlocking {
        var calls = 0
        HttpClient(MockEngine { request ->
            assertEquals("route", request.url.parameters["busRouteId"])
            when (request.url.encodedPath.substringAfterLast('/')) {
                "getBusPosByRtid" -> respond(response(positions))
                "getArrInfoByRouteAll" -> if (++calls == 1) respond(response(arrivals)) else throw IOException()
                else -> error("Unexpected request")
            }
        }).use { client ->
            val repo = SeoulTransitSearchRepository("test", client)
            val first = requireNotNull(repo.getRoutePositions(route))
            assertEquals(listOf(8, 0, null, null), first.map { it.remainingSeats })
            assertEquals(first.map { it.copy(remainingSeats = null) }, repo.getRoutePositions(route))
            assertEquals(2, calls)
        }
    }

    @Test
    fun `an optional seat request still respects cancellation`() = runBlocking {
        HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("getBusPosByRtid")) respond(response(positions))
            else throw CancellationException("Cancelled")
        }).use { client ->
            val repo = SeoulTransitSearchRepository("test", client)
            val failure = runCatching { repo.getRoutePositions(route) }.exceptionOrNull()
            assertTrue(failure is CancellationException)
        }
    }

    @Test
    fun `Seoul skips unnecessary lookups and does not retry a rejected seat subscription`() = runBlocking {
        var calls = 0
        var items = positions
        HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("getBusPosByRtid")) respond(response(items))
            else {
                calls++
                respond(response(code = "7"))
            }
        }).use { client ->
            val repo = SeoulTransitSearchRepository("test", client)
            repo.getRoutePositions(route.copy(route = route.route.copy(routeType = TransitRouteType(BusDataProvider.SEOUL, "3"))))
            items = "<itemList><vehId>0</vehId><plainNo>a</plainNo></itemList>"
            assertNull(repo.getRoutePositions(route)!!.single().remainingSeats)
            assertEquals(0, calls)
            items = positions
            repeat(2) { assertEquals(4, repo.getRoutePositions(route)!!.size) }
            assertEquals(1, calls)
        }
    }

    @Test
    fun `arrival fallback reuses its response and picks up valid counts on repeated vehicles`() = runBlocking {
        val requests = mutableListOf<String>()
        HttpClient(MockEngine { request ->
            val endpoint = request.url.encodedPath.substringAfterLast('/')
            requests += endpoint
            if (endpoint == "getBusPosByRtid") respond(response(code = "7"))
            else respond(response(arrivals.replace("Div2>2", "Div2>0") + arrivals))
        }).use { client ->
            val repo = SeoulTransitSearchRepository("test", client)
            val vehicles = requireNotNull(repo.getRoutePositions(route))
            assertEquals(listOf("b" to 0, "a" to 8), vehicles.map { it.vehicleId to it.remainingSeats })
            assertEquals(listOf("getBusPosByRtid", "getArrInfoByRouteAll"), requests)
        }
    }
}
