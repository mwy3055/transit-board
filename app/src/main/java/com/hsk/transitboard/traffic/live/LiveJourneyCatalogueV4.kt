package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.data.bus.SEOUL_BUS_API
import com.hsk.transitboard.traffic.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.builtins.ListSerializer

data class CatalogueResult(val patterns: List<JourneyLinePattern>, val messages: List<String> = emptyList())

/** Bus station occurrences keep the official order, including the return trip and virtual stops. */
class LiveJourneyCatalogue(
    private val credentials: TrafficCredentials,
    private val transport: TrafficTransport,
    railJson: String,
) : JourneyCatalogue {
    private val rail = trafficJson.decodeFromString(ListSerializer(JourneyLinePattern.serializer()), railJson)
    private val cached = mutableMapOf<Pair<TransitIdentity, String>, JourneyLinePattern>()
    override suspend fun search(mode: JourneyMode, query: String): List<JourneyLinePattern> =
        searchIn("서울", mode, query).patterns
    override suspend fun pattern(line: TransitIdentity, direction: String): JourneyLinePattern? =
        rail.firstOrNull { it.line == line && it.direction == direction } ?: cached[line to direction]

    suspend fun searchIn(region: String, mode: JourneyMode, query: String): CatalogueResult {
        if (mode == JourneyMode.RAIL) {
            val q = query.trim().replace(" ", "").removeSuffix("선")
            return CatalogueResult(rail.filter {
                q.isEmpty() || it.label.replace(" ", "").contains(q) || it.stops.any { s -> s.name.contains(q) }
            })
        }
        val q = query.trim().removeSuffix("번").trim()
        if (q.isEmpty()) return CatalogueResult(emptyList())
        val key = if (region == "서울") credentials.seoulBus else credentials.publicData
        if (key.isBlank()) return CatalogueResult(emptyList(), listOf(region + " 버스 노선 조회 설정이 필요합니다."))
        val found = safeQuery {
            when (region) {
                "서울" -> seoul(q)
                "경기" -> gbis(q)
                "인천" -> tago(q)
                else -> error("지원 지역을 선택해 주세요.")
            }
        }
        return found.getOrElse { failure -> CatalogueResult(emptyList(), listOf(
            if (failure is TrafficTlsFailure) "서버와 보안 연결을 확인하지 못했습니다. 네트워크·인증서 설정을 확인해 주세요."
            else "노선을 조회하지 못했습니다. 잠시 후 다시 검색해 주세요.")) }
            .also { result -> result.patterns.forEach { cached[it.line to it.direction] = it } }
    }

    private suspend fun seoul(query: String): CatalogueResult {
        suspend fun request(endpoint: String, params: Map<String, String>) =
            seoulItems(transport.get("$SEOUL_BUS_API/busRouteInfo/" + endpoint,
                params + ("serviceKey" to credentials.seoulBus)))
        val routes = request("getBusRouteList", mapOf("strSrch" to query))
        val matching = routes.filter { it.text("busRouteNm") == query }.ifEmpty { routes }
        val chosen = matching.take(10)
        return load(chosen.size, matching.size > 10) { index ->
            val route = chosen[index]
            val id = route.text("busRouteId"); require(id.isNotBlank())
            val stops = request("getStaionByRoute", mapOf("busRouteId" to id)).map { row ->
                val order = row.text("seq").toInt()
                JourneyStop(TransitIdentity("seoul-bus-stop", row.text("station")), row.text("stationNm"), order,
                    point(row.text("gpsY"), row.text("gpsX")),
                    boardingAllowed = row.text("stationNo") != "미정차" && labelledBoardingStop(row.text("stationNm")))
            }.sortedBy { it.order }
            makeBus("seoul-bus", id, route.text("busRouteNm"), "서울", stops)
        }
    }
    private suspend fun gbis(query: String): CatalogueResult {
        suspend fun request(endpoint: String, params: Map<String, String>, itemKey: String): List<kotlinx.serialization.json.JsonObject> {
            val root = readResponseBody(transport.get("https://apis.data.go.kr/6410000/busrouteservice/v2/" + endpoint,
                params + mapOf("serviceKey" to credentials.publicData, "format" to "json")))
            val code = root["msgHeader"].obj().text("resultCode")
            if (code == "4") return emptyList()
            check(code == "0")
            return (root["msgBody"] as? kotlinx.serialization.json.JsonObject)?.get(itemKey).rows()
        }
        val routes = request("getBusRouteListv2", mapOf("keyword" to query), "busRouteList")
        val matching = routes.filter { it.text("routeName") == query }.ifEmpty { routes }
        val chosen = matching.take(10)
        return load(chosen.size, matching.size > 10) { index ->
            val r = chosen[index]; val id = r.text("routeId"); require(id.isNotBlank())
            val stops = request("getBusRouteStationListv2", mapOf("routeId" to id), "busRouteStationList").map { row ->
                JourneyStop(TransitIdentity("gbis-stop", row.text("stationId")), row.text("stationName"),
                    row.text("stationSeq").toInt(), point(row.text("y"), row.text("x")),
                    boardingAllowed = labelledBoardingStop(row.text("stationName")))
            }.sortedBy { it.order }
            makeBus("gbis", id, r.text("routeName"), r.text("regionName").ifBlank { "경기" }, stops)
        }
    }
    private suspend fun tago(query: String): CatalogueResult {
        suspend fun request(endpoint: String, params: Map<String, String>): Pair<List<kotlinx.serialization.json.JsonObject>, Int> {
            val root = readResponseBody(transport.get("https://apis.data.go.kr/1613000/BusRouteInfoInqireService/" + endpoint,
                params + mapOf("serviceKey" to credentials.publicData, "_type" to "json", "cityCode" to "23",
                    "numOfRows" to "200", "pageNo" to "1")))
            check(root["header"].obj().text("resultCode") == "00")
            val body = root["body"].obj()
            return (body["items"] as? kotlinx.serialization.json.JsonObject)?.get("item").rows() to body.text("totalCount").toInt()
        }
        val (routes, count) = request("getRouteNoList", mapOf("routeNo" to query))
        val matching = routes.filter { it.text("routeno") == query }.ifEmpty { routes }
        val chosen = matching.take(10)
        return load(chosen.size, matching.size > 10 || count > routes.size) { index ->
            val r = chosen[index]; val id = r.text("routeid"); require(id.isNotBlank())
            val (raw, total) = request("getRouteAcctoThrghSttnList", mapOf("routeId" to id))
            check(total <= raw.size) // Never silently save a truncated route.
            val stops = raw.map { row ->
                JourneyStop(TransitIdentity("tago-stop", row.text("nodeid")), row.text("nodenm"),
                    row.text("nodeord").toInt(), point(row.text("gpslati"), row.text("gpslong")),
                    boardingAllowed = labelledBoardingStop(row.text("nodenm")))
            }.sortedBy { it.order }
            makeBus("tago-23", id, r.text("routeno"), "인천", stops)
        }
    }
    private suspend fun load(count: Int, truncated: Boolean, block: suspend (Int) -> JourneyLinePattern): CatalogueResult = coroutineScope {
        // Ten exact/specific matches at most; each failed pattern is reported, not turned into an empty success.
        val results = (0 until count).map { index -> async { safeQuery { block(index) } } }.map { it.await() }
        CatalogueResult(results.mapNotNull { it.getOrNull() }, buildList {
            if (truncated) add("최대 10개 노선을 표시합니다. 번호를 더 정확히 입력해 주세요.")
            if (results.any { it.isFailure }) add("일부 노선의 정류장을 읽지 못했습니다. 다시 검색해 주세요.")
        })
    }
    private fun makeBus(provider: String, id: String, label: String, region: String, stops: List<JourneyStop>): JourneyLinePattern {
        val revision = sha256(trafficJson.encodeToString(ListSerializer(JourneyStop.serializer()), stops))
        return JourneyLinePattern(TransitIdentity(provider, id), label, JourneyMode.BUS, region,
            "ordered", stops.first().name + " → " + stops.last().name + " · 운행 순서", revision, stops)
    }
}
internal fun seoulItems(body: String): List<org.w3c.dom.Element> {
    val root = xml(body)
    val code = root.text("headerCd")
    check(code == "0" || code == "4")
    return if (code == "4") emptyList() else root.rows("itemList")
}
internal fun point(lat: String, lon: String): TrafficPoint? {
    val y = lat.toDoubleOrNull() ?: return null; val x = lon.toDoubleOrNull() ?: return null
    return if (y in 33.0..39.5 && x in 124.0..132.0) TrafficPoint(y, x) else null
}

/** Explicit provider labels are non-boarding points; retain them in the ordered route. */
internal fun labelledBoardingStop(name: String): Boolean {
    val value = name.trim()
    return value.isNotBlank() && value !in setOf("미정차", "가상정류장") &&
        listOf("(경유)", "(미정차)", "(가상)").none(value::endsWith)
}
