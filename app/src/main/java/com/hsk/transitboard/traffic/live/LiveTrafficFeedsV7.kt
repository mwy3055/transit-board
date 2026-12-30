package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.traffic.*
import java.net.URLEncoder
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlinx.serialization.json.*

data class SourceObservation(
    val title: String,
    val detail: String,
    val updatedAtMillis: Long? = null,
    val showInOverview: Boolean = false,
)

/** Details are published with the exact completed report, never from a cancelled previous request. */
class LiveTrafficRepository(
    private val credentials: TrafficCredentials,
    private val transport: TrafficTransport,
    private val itsPolicy: ItsEventRequestPolicy? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : JourneyTrafficRepository, ExplicitJourneyTrafficRefresh {
    private val details = linkedMapOf<String, List<SourceObservation>>()
    fun observations(requestKey: String): List<SourceObservation> = details[requestKey].orEmpty()
    override suspend fun query(journey: SavedJourney): JourneyTrafficReport = queryInternal(journey, false)
    override suspend fun queryFresh(journey: SavedJourney): JourneyTrafficReport = queryInternal(journey, true)
    private suspend fun queryInternal(journey: SavedJourney, force: Boolean): JourneyTrafficReport {
        val rail = SeoulRailFeed(credentials.seoulOpenData, transport, credentials.seoulSubway, nowMillis)
        val road = ItsIncidentFeed(credentials.its, transport, nowMillis)
        val managed = itsPolicy?.let { ManagedItsFeed(road, it, credentials.its.isNotBlank(), force) }
        val report = DefaultJourneyTrafficRepository(listOf(rail, managed ?: road), nowMillis = nowMillis).query(journey)
        if (report.outcome != TrafficFetchOutcome.FAILED) {
            details[report.requestKey] = rail.observations + (managed?.observations ?: road.observations)
        }
        if (details.size > 20) details.remove(details.keys.first())
        return report
    }
}

class ItsIncidentFeed(
    private val key: String,
    private val transport: TrafficTransport,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : JourneyTrafficFeed {
    override val name = "국가교통정보센터"
    val observations = mutableListOf<SourceObservation>()
    override fun supports(leg: JourneyLeg) = leg.mode == JourneyMode.BUS
    override suspend fun query(legs: List<JourneyLeg>): TrafficFeedResult {
        if (key.isBlank()) {
            observations += SourceObservation("도로 교통정보 · 설정 필요", "ITS 인증키를 설정하면 주변 사고·공사 제보를 확인할 수 있어요.", showInOverview = true)
            return TrafficFeedResult(emptyList(), coverage = legs.map { LegTrafficCoverage(it.id, TrafficCoverage.UNAVAILABLE, "ITS 설정 필요") })
        }
        val points = legs.flatMap { it.stops }.mapNotNull { it.point }
        if (points.isEmpty()) {
            observations += SourceObservation("도로 교통정보", "정류장 좌표가 없어 주변 제보를 조회할 수 없어요.", showInOverview = true)
            return TrafficFeedResult(emptyList(), coverage = legs.map { LegTrafficCoverage(it.id, TrafficCoverage.UNAVAILABLE, "정류장 좌표 없음") })
        }
        val body = transport.get("https://openapi.its.go.kr:9443/eventInfo",
            requireNotNull(itsEventQueryParameters(legs)) + ("apiKey" to key))
        val root = xml(body)
        check(root.text("resultCode") == "0")
        val rows = root.rows("item")
        val total = root.text("totalCount").toInt()
        check(total == rows.size) // Do not interpret a truncated feed as complete.
        val now = nowMillis()
        val incidents = rows.mapNotNull { row ->
            val location = point(row.text("coordY"), row.text("coordX")) ?: return@mapNotNull null
            val start = parseTrafficTime(row.text("startDate")) ?: return@mapNotNull null
            val end = parseTrafficTime(row.text("endDate"))
            val message = row.text("message").ifBlank { row.text("eventDetailType") }
            if (message.isBlank()) return@mapNotNull null
            TrafficIncident(
                TransitIdentity("its-event", sha256(row.text("linkId") + "|" + start + "|" + message)),
                row.text("roadName").ifBlank { "도로" } + " · " + row.text("eventType").ifBlank { "교통 제보" },
                message, name, start,
                state = when { end == null -> IncidentState.UNKNOWN; end < now -> IncidentState.ENDED; else -> IncidentState.CURRENT },
                validUntilMillis = end?.takeIf { it >= now },
                startsAtMillis = start, endedAtMillis = end?.takeIf { it < now }, point = location,
                // No RoadKey: a shared identifier alone cannot establish an elevated/surface road match.
            )
        }
        if (incidents.size != total) {
            val unreadableCount = total - incidents.size
            observations += SourceObservation("도로 제보 일부 확인 불가", "위치·시간·내용을 읽을 수 없는 제보 " + unreadableCount + "건", showInOverview = true)
        }
        for (leg in legs) {
            val label = if (leg.label.all(Char::isDigit)) leg.label + "번" else leg.label
            val detail = when {
                leg.stops.none { it.point != null } -> "정류장 좌표가 없어 주변 제보를 조회할 수 없어요."
                incidents.size == total && incidents.none { busRoadIncidentLocation(it, listOf(leg)) != null } ->
                    "확인한 정류장·경유 지점 120m 안에 등록된 제보가 없어요."
                else -> continue
            }
            observations += SourceObservation("$label 주변 제보", detail, showInOverview = true)
        }
        return TrafficFeedResult(incidents, coverage = legs.map {
            if (it.stops.any { stop -> stop.point != null }) {
                LegTrafficCoverage(it.id, TrafficCoverage.PARTIAL, "정류장·경유 지점 주변 제보")
            } else {
                LegTrafficCoverage(it.id, TrafficCoverage.UNAVAILABLE, "정류장 좌표 없음")
            }
        }, sourceUpdatedAtMillis = now)
    }
}

class SeoulRailFeed(
    private val key: String,
    private val transport: TrafficTransport,
    private val subwayKey: String = "",
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : JourneyTrafficFeed {
    override val name = "서울 열린데이터광장"
    val observations = mutableListOf<SourceObservation>()
    override fun supports(leg: JourneyLeg) = leg.mode == JourneyMode.RAIL
    override suspend fun query(legs: List<JourneyLeg>): TrafficFeedResult {
        if (key.isBlank() && subwayKey.isBlank()) {
            observations += SourceObservation("전철 교통정보 · 설정 필요", "서울 열린데이터광장 인증키를 설정하면 운행 공지를 확인할 수 있어요.", showInOverview = true)
            return TrafficFeedResult(emptyList(), coverage = legs.map { LegTrafficCoverage(it.id, TrafficCoverage.UNAVAILABLE, "서울 열린데이터광장 설정 필요") })
        }
        // Keys are URL path components in this API. Never include URLs or exceptions in UI/logs.
        val encodedKey = URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        val notices: Result<List<TrafficIncident>> = if (key.isNotBlank()) safeQuery { loadNotices(encodedKey, legs) }
            else Result.success(emptyList())
        val noticeSucceeded = key.isNotBlank() && notices.isSuccess
        val incidents = notices.getOrDefault(emptyList())
        if (key.isBlank()) {
            observations += SourceObservation("운행 공지 · 설정 필요", "서울 열린데이터광장 일반 인증키를 설정해 주세요.", showInOverview = true)
        } else if (notices.isFailure) {
            observations += SourceObservation("전철 공지 조회 실패", "서울교통공사 공지를 받아오지 못했어요.", showInOverview = true)
        } else {
            val routes = legs.filter { leg -> incidents.none { it.railNotice?.showInOverview == true && it.lineNotice?.overlaps(leg) == true } }
                .map { it.label + " " + it.directionLabel }.distinct()
            if (routes.isNotEmpty()) {
                val labels = routes.joinToString(", ")
                observations += SourceObservation("전철 공지", "$labels 이용 구간에 해당하는 최근 운행 변경 공지가 없어요.", showInOverview = true)
            } else {
                observations += SourceObservation("전철 공지", "서울교통공사 운행 공지를 조회했어요.")
            }
        }
        var positionSuccess = false
        if (subwayKey.isBlank()) observations += SourceObservation("열차 위치 · 설정 필요", "실시간 지하철 전용 인증키를 추가해 주세요.")
        val encodedSubwayKey = URLEncoder.encode(subwayKey, "UTF-8").replace("+", "%20")
        for ((_, selected) in legs.groupBy { it.line }) {
            if (subwayKey.isBlank()) continue
            val line = selected.first().label
            val result = safeQuery {
                val encodedLine = URLEncoder.encode(line, "UTF-8").replace("+", "%20")
                val root = parseObject(transport.get(
                    "http://swopenAPI.seoul.go.kr/api/subway/" + encodedSubwayKey + "/json/realtimePosition/0/1000/" + encodedLine, emptyMap()))
                check(root["errorMessage"].obj().text("code") == "INFO-000")
                val raw = root["realtimePositionList"].rows()
                check(root["errorMessage"].obj().text("total").toIntOrNull()?.let { it <= raw.size } != false)
                val now = nowMillis()
                val fresh = raw.filter { row ->
                    val at = parseTrafficTime(row.text("recptnDt"))
                    at != null && at <= now && now - at <= 180_000 && row.text("subwayNm") == line
                }.filter { it.text("trainNo").isNotBlank() }
                    .groupBy { it.text("trainNo") }.values.map { records ->
                        records.maxBy { parseTrafficTime(it.text("recptnDt"))!! }
                    }
                val trainsByStation = fresh.groupBy { it.text("updnLine") to normalizeStation(it.text("statnNm")) }
                selected.map { leg ->
                    // The leg is already in travel order, including trips across a circular line's starting point.
                    val trains = leg.stops.map { normalizeStation(it.name) }.distinct()
                        .flatMap { station -> trainsByStation[leg.direction to station].orEmpty() }
                    SourceObservation(line + " · " + leg.directionLabel,
                        if (trains.isEmpty()) "최근 3분 이내에 받은 이용 구간의 열차 위치가 없어요."
                        else "이용 구간 열차 위치 " + trains.size + "건 · " +
                            trains.joinToString(", ") { it.text("statnNm") },
                        trains.mapNotNull { parseTrafficTime(it.text("recptnDt")) }.minOrNull())
                }
            }
            result.onSuccess { observations += it; positionSuccess = true }
                .onFailure { observations += SourceObservation(line, "열차 위치를 조회하지 못했습니다.") }
        }
        if (!noticeSucceeded && !positionSuccess) error("전철 정보 조회 실패")
        return TrafficFeedResult(incidents, coverage = legs.map { LegTrafficCoverage(it.id, TrafficCoverage.PARTIAL, "열차 위치·제공 공지에 한함 · 지연 보장 없음") })
    }

    private suspend fun loadNotices(encodedKey: String, legs: List<JourneyLeg>): List<TrafficIncident> {
        val all = mutableListOf<JsonObject>()
        var start = 1
        var total: Int
        var expectedTotal: Int? = null
        val seenPages = mutableSetOf<String>()
        var pageCount = 0
        do {
            val root = readResponseBody(transport.get("http://openapi.seoul.go.kr:8088/" + encodedKey +
                "/json/getNtceList/" + start + "/" + (start + 999) + "/", emptyMap()))
            check(root["header"].obj().text("resultCode") == "00")
            val body = root["body"].obj()
            total = body.text("totalCount").toInt()
            check(total in 0..10_000 && (expectedTotal == null || expectedTotal == total))
            expectedTotal = total
            val expectedPage = (start - 1) / 1000 + 1
            check(body.text("pageNo").toIntOrNull()?.let { it == expectedPage } != false)
            check(++pageCount <= 10)
            val rows = (body["items"] as? JsonObject)?.get("item").rows()
            check(total == 0 || rows.isNotEmpty())
            if (rows.isNotEmpty()) check(seenPages.add(sha256(rows.toString())))
            all += rows; start += 1000
            check(total <= 10_000)
        } while (all.size < total)
        check(all.size == total)
        return parseSeoulRailNotices(all, legs, nowMillis(), sourceName = "서울교통공사")
    }
}
internal fun normalizeStation(value: String): String = value.substringBefore("(").removeSuffix("역").trim()
internal fun parseTrafficTime(value: String): Long? {
    val formats = listOf("yyyyMMddHHmmss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss")
    for (pattern in formats) {
        val format = SimpleDateFormat(pattern, Locale.ROOT).apply { isLenient = false; timeZone = TimeZone.getTimeZone("Asia/Seoul") }
        val pos = ParsePosition(0); val date = format.parse(value, pos)
        if (date != null && pos.index == value.length) return date.time
    }
    return null
}
