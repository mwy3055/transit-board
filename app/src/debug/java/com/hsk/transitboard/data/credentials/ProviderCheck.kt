package com.hsk.transitboard.data.credentials

import com.hsk.transitboard.traffic.JourneyLeg
import com.hsk.transitboard.traffic.JourneyMode
import com.hsk.transitboard.traffic.JourneyStop
import com.hsk.transitboard.traffic.TrafficPoint
import com.hsk.transitboard.traffic.TransitIdentity
import com.hsk.transitboard.traffic.live.ItsEventRequestPolicy
import com.hsk.transitboard.traffic.live.ItsIncidentFeed
import com.hsk.transitboard.traffic.live.ItsPolicyReason
import com.hsk.transitboard.traffic.live.TrafficCredentials
import com.hsk.transitboard.traffic.live.TrafficTransport
import com.hsk.transitboard.traffic.live.obj
import com.hsk.transitboard.traffic.live.parseObject
import com.hsk.transitboard.traffic.live.readResponseBody
import com.hsk.transitboard.traffic.live.rows
import com.hsk.transitboard.traffic.live.text
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException

/** One fixed public request per method. Never print URLs, exception messages or response text. */
internal enum class ProviderCheck(val method: String) {
    GBIS("verifyGbis"), TAGO("verifyTago"), NOTICES("verifyNotices"),
    SUBWAY("verifySubway"), ITS("verifyIts");

    suspend fun run(keys: TrafficCredentials, transport: TrafficTransport, filesDir: File): String {
        val key = when (this) {
            GBIS, TAGO -> keys.publicData
            NOTICES -> keys.seoulOpenData
            SUBWAY -> keys.seoulSubway
            ITS -> keys.its
        }
        if (key.isBlank()) return "missing"
        return try {
            when (this) {
                GBIS -> {
                    val data = readResponseBody(transport.get(
                        "https://apis.data.go.kr/6410000/busrouteservice/v2/getBusRouteListv2",
                        mapOf("serviceKey" to key, "format" to "json", "keyword" to "1000"),
                    ))
                    if (data["msgHeader"].obj().text("resultCode") != "0") return "api_rejected"
                    val routes = data["msgBody"].obj()["busRouteList"].rows()
                    val matches = routes.count { it.text("routeName") == "1000" && it.text("routeId").isNotBlank() }
                    "ok_code_0_rows_${routes.size}_exact_$matches"
                }
                TAGO -> {
                    val data = readResponseBody(transport.get(
                        "https://apis.data.go.kr/1613000/BusRouteInfoInqireService/getRouteNoList",
                        mapOf("serviceKey" to key, "_type" to "json", "cityCode" to "23",
                            "routeNo" to "8", "numOfRows" to "200", "pageNo" to "1"),
                    ))
                    if (data["header"].obj().text("resultCode") != "00") return "api_rejected"
                    val routes = data["body"].obj()["items"].obj()["item"].rows()
                    val matches = routes.count { it.text("routeno") == "8" && it.text("routeid").isNotBlank() }
                    "ok_code_00_rows_${routes.size}_exact_$matches"
                }
                NOTICES -> {
                    // Check only the first page, without triggering the full notice feed's paging loop.
                    val data = readResponseBody(transport.get(
                        "http://openapi.seoul.go.kr:8088/${encode(key)}/json/getNtceList/1/1000/", emptyMap(),
                    ))
                    if (data["header"].obj().text("resultCode") != "00") return "api_rejected"
                    val body = data["body"].obj()
                    val total = body.text("totalCount").toInt()
                    val rows = if (total == 0) 0 else body["items"].obj()["item"].rows().size
                    check(total >= rows && (rows > 0 || total == 0))
                    "ok_code_00_first_${rows}_total_$total"
                }
                SUBWAY -> {
                    val data = parseObject(transport.get(
                        "http://swopenapi.seoul.go.kr/api/subway/${encode(key)}/json/realtimePosition/0/1000/${encode("2호선")}",
                        emptyMap(),
                    ))
                    if (data["errorMessage"].obj().text("code") != "INFO-000") return "api_rejected"
                    val positions = data["realtimePositionList"].rows()
                    val trains = positions.filter { it.text("subwayNm") == "2호선" && it.text("recptnDt").isNotBlank() }
                        .map { it.text("trainNo") }.filter(String::isNotBlank).distinct()
                    "ok_code_INFO-000_rows_${positions.size}_trains_${trains.size}"
                }
                ITS -> verifyIts(key, transport, filesDir)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SSLException) {
            "tls_error"
        } catch (_: IOException) {
            "network_error"
        } catch (_: Exception) {
            "response_error"
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private suspend fun verifyIts(key: String, transport: TrafficTransport, filesDir: File): String {
        // Fixed coordinates around Seoul City Hall and Gwanghwamun, independent of the user's location.
        val legs = listOf(JourneyLeg(
            "probe", TransitIdentity("example", "seoul"), "서울 도심", JourneyMode.BUS,
            "서울", "north", "북행", "public-v1",
            listOf(
                JourneyStop(TransitIdentity("example", "cityhall"), "시청", 1, TrafficPoint(37.5663, 126.9780)),
                JourneyStop(TransitIdentity("example", "gwanghwamun"), "광화문", 2, TrafficPoint(37.5756, 126.9769)),
            ),
        ))
        val policy = ItsEventRequestPolicy(File(filesDir, "its-query-v1/eventInfo"))
        val result = policy.query(legs) { ItsIncidentFeed(key, transport).query(legs) }
        return when (result.reason) {
            ItsPolicyReason.FRESH, ItsPolicyReason.FRESH_NOT_SAVED ->
                "ok_code_0_incidents_${result.feed.incidents.size}_used_${result.used}"
            else -> "no_live_result_${result.reason.name}"
        }
    }
}
