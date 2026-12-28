package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.traffic.IncidentState
import com.hsk.transitboard.traffic.JourneyLeg
import com.hsk.transitboard.traffic.JourneyMode
import com.hsk.transitboard.traffic.LineNoticeScope
import com.hsk.transitboard.traffic.RailNoticeDetails
import com.hsk.transitboard.traffic.RailNoticeStatus
import com.hsk.transitboard.traffic.TrafficIncident
import com.hsk.transitboard.traffic.TransitIdentity
import com.hsk.transitboard.traffic.sha256
import kotlinx.serialization.json.JsonObject

private const val DAY_MILLIS = 86_400_000L
private val fieldSeparator = Regex("""[,;/\s]+""")
private val lineSeparator = Regex("""[,;/]""")
private val whitespace = Regex("""\s+""")
private val numberedLine = Regex("""^(\d+호선)(?:\s*\([^)]*\))?$""")
private val lineFourBranch = Regex("""4호선\s*\(?\s*(안산선|과천선|진접선)""")
private val stationCode = Regex("""[A-Z]?\d{3,5}""")
private val exerciseNotice = Regex("""훈련상황|테스트|모의훈련|안전한국훈련""")
private val currentDelay = Regex("""(?:지연|순연)(?:운행)?(?:이)?(?:되고있|하고있|운행중|운행되고있|중(?:이|입|인|$)|됩니다)""")
private val currentSuspension = Regex("""운행(?:이|을)?(?:중단|중지|정지)(?:되고있|하고있|중(?:이|입|인|$))""")
private val currentBypass = Regex("""무정차(?:로)?통과(?:하고있|중(?:이|입|인|$))""")
private val resumedOperation = Regex("""운행(?:을)?재개(?:중|했습니다|되었습니다|됐습니다|합니다|하였습니다)""")
private val normalOperation = Regex("""정상운행(?:중|합니다|입니다|하고있|됩니다|재개(?:중|했습니다|되었습니다|됐습니다|합니다|$))""")
private val plannedNotice = Regex("""사전안내|예정|계획|지연될수|무정차통과할수|정상운행까지|정상운행을위한""")
private val announcedRecoveryTitle = Regex("""(?:정상운행|운행재개)(?:안내)?$""")
private val bypassEnded = Regex("""무정차(?:로)?통과(?:는|가)?종료(?!예정|계획|할|될|까지)""")
private val delayEnded = Regex("""지연(?:운행)?(?:은|이)?종료(?!예정|계획|할|될|까지)""")

internal fun parseSeoulRailNotices(
    rows: List<JsonObject>,
    legs: List<JourneyLeg>,
    now: Long,
    sourceName: String,
): List<TrafficIncident> {
    val notices = rows.mapNotNull { parseNotice(it, now) }
    return legs.filter { it.mode == JourneyMode.RAIL }.flatMap { leg ->
        val scoped = notices.mapNotNull { notice -> notice.forLeg(leg) }
        scoped.map { current ->
            val recovery = scoped.filter { it.resolves(current) }.minByOrNull { it.notice.at }
            current.toIncident(leg, sourceName, now, recovery?.notice)
        }
    }.distinctBy { it.identity }
}

private data class Notice(
    private val row: JsonObject,
    val at: Long,
    val title: String,
    val description: String,
    val lineNames: Set<String>,
    val stationCodes: Set<String>,
    val wholeLine: Boolean,
    val rawDirections: String,
    val kindCode: String,
    val starts: Long?,
    val ends: Long?,
    val status: RailNoticeStatus,
    val resolvedStatuses: Set<RailNoticeStatus>,
    val residualDelay: Boolean,
    val operational: Boolean,
) {
    // Compute once for a matching publication, independent of leg and JSON field order.
    val publicationId by lazy(LazyThreadSafetyMode.NONE) {
        TransitIdentity("seoul-rail-notice", sha256(JsonObject(row.toSortedMap()).toString()))
    }

    fun forLeg(leg: JourneyLeg): LegNotice? {
        if (leg.label !in lineNames.map(::canonicalLineName)) return null
        val direction = noticeDirection(leg.label, rawDirections, title)
        if (direction != null && leg.direction !in direction.codes) return null

        val metroStops = leg.stops.filter { it.identity.provider == "seoulmetro-station" }
        val matchingStops = metroStops.filter { it.identity.value in stationCodes }
        // A single code names a station. A list can contain only the ends of a section,
        // so absence from a multi-code list cannot prove absence from that section.
        if (stationCodes.size == 1 && metroStops.size == leg.stops.size && matchingStops.isEmpty()) {
            return null
        }
        val branch = lineFourBranch.find(lineNames.joinToString(" ") + " " + title)
            ?.groupValues?.get(1)?.takeIf { leg.label == "4호선" }
        val stops = matchingStops.map { if (it.name.endsWith("역")) it.name else it.name + "역" }.distinct()
        val line = listOfNotNull(leg.label, branch).joinToString(" ")
        val extent = when {
            wholeLine -> "$line 전 구간 공지"
            stops.size == 1 -> "$line · ${stops.single()} 포함"
            stops.isNotEmpty() -> "$line · ${stops.first()} 등 이용 역 ${stops.size}곳 포함"
            else -> "$line 노선 공지"
        }
        val scope = listOfNotNull(extent, direction?.label).joinToString(" · ")
        return LegNotice(this, scope, branch, direction?.codes)
    }
}

private data class NoticeDirection(val codes: Set<String>, val label: String)

private fun noticeDirection(line: String, raw: String, title: String): NoticeDirection? {
    val words = raw.split(fieldSeparator).filter { it.isNotEmpty() }.toSet()
    val inbound = if (line == "2호선") "내선" else "상행"
    val outbound = if (line == "2호선") "외선" else "하행"
    if (words.isNotEmpty()) {
        return when {
            words == setOf(inbound) -> NoticeDirection(setOf("0"), inbound)
            words == setOf(outbound) -> NoticeDirection(setOf("1"), outbound)
            words == setOf(inbound, outbound) || words == setOf("상행", "하행") ->
                NoticeDirection(setOf("0", "1"), "$inbound·$outbound")
            else -> null
        }
    }

    val compactTitle = title.replace(whitespace, "")
    val label = when (line) {
        "2호선" -> listOf("내선순환", "외선순환").singleOrNull { it in compactTitle }
        "4호선" -> listOf("사당방면", "오이도방면", "진접방면", "당고개방면")
            .singleOrNull { it in compactTitle }
        else -> null
    } ?: return null
    val inboundLabel = label in setOf("내선순환", "진접방면", "당고개방면")
    return NoticeDirection(setOf(if (inboundLabel) "0" else "1"), label.replace("방면", " 방면"))
}

private fun canonicalLineName(raw: String): String =
    numberedLine.matchEntire(raw)?.groupValues?.get(1) ?: raw

private fun parseNotice(row: JsonObject, now: Long): Notice? {
    val at = parseTrafficTime(row.text("noftOcrnDt")) ?: return null
    if (at < 0 || at > now || now - at > 7 * DAY_MILLIS) return null
    val title = row.text("noftTtl").trim()
    if (title.isEmpty() || exerciseNotice.containsMatchIn(title)) return null
    val lineNames = row.text("lineNmLst").split(lineSeparator).map(String::trim)
        .filter(String::isNotEmpty).toSet()
    if (lineNames.isEmpty()) return null

    val description = row.text("noftCn").trim()
    val compactTitle = title.replace(whitespace, "")
    val compactBody = description.replace(whitespace, "")
    val text = "$compactTitle $compactBody"
    val kindCode = row.text("noftSeCd")
    val residualDelay = currentDelay.containsMatchIn(compactBody)
    val starts = parseTrafficTime(row.text("xcseSitnBgngDt"))
    val prospective = plannedNotice.containsMatchIn(text) || starts?.let { it > now } == true
    val resolved = recoveredStatuses(compactTitle, compactBody, prospective, residualDelay)
    val status = when {
        currentSuspension.containsMatchIn(compactBody) -> RailNoticeStatus.SUSPENDED
        currentBypass.containsMatchIn(compactBody) -> RailNoticeStatus.BYPASS
        residualDelay -> RailNoticeStatus.DELAY
        resolved.isNotEmpty() -> RailNoticeStatus.RESUMED
        prospective -> RailNoticeStatus.OTHER
        listOf("운행중단", "운행중지", "운행정지").any { it in text } -> RailNoticeStatus.SUSPENDED
        "무정차통과" in text || row.text("nonstopYn") == "Y" -> RailNoticeStatus.BYPASS
        kindCode == "5" || "열차지연" in text || "지연운행" in text -> RailNoticeStatus.DELAY
        else -> RailNoticeStatus.OTHER
    }
    val stationField = row.text("stnSctnCdLst")
    val codes = stationField.split(fieldSeparator).filter(String::isNotEmpty)
    return Notice(
        row = row,
        at = at,
        title = title,
        description = description,
        lineNames = lineNames,
        stationCodes = codes.takeIf { it.all(stationCode::matches) }?.toSet().orEmpty(),
        wholeLine = stationField.replace(whitespace, "") == "전구간",
        rawDirections = row.text("upbdnbSe"),
        kindCode = kindCode,
        starts = starts,
        ends = parseTrafficTime(row.text("xcseSitnEndDt")),
        status = status,
        resolvedStatuses = resolved,
        residualDelay = residualDelay,
        operational = prospective || status != RailNoticeStatus.OTHER || kindCode in setOf("1", "2", "3", "4"),
    )
}

private fun recoveredStatuses(
    title: String,
    body: String,
    prospective: Boolean,
    residualDelay: Boolean,
): Set<RailNoticeStatus> {
    val text = "$title $body"
    val normal = normalOperation.containsMatchIn(text) ||
        (!prospective && announcedRecoveryTitle.containsMatchIn(title))
    val resumed = resumedOperation.containsMatchIn(text) ||
        (!prospective && Regex("""운행재개(?:안내)?$""").containsMatchIn(title))
    return buildSet {
        if (normal || resumed) add(RailNoticeStatus.SUSPENDED)
        if (normal || bypassEnded.containsMatchIn(text)) add(RailNoticeStatus.BYPASS)
        if ((normal || delayEnded.containsMatchIn(text)) && !residualDelay) add(RailNoticeStatus.DELAY)
    }
}

private data class LegNotice(
    val notice: Notice,
    val scope: String,
    val branch: String?,
    val directions: Set<String>?,
) {
    fun resolves(previous: LegNotice): Boolean {
        if (notice.at <= previous.notice.at || previous.notice.status !in notice.resolvedStatuses) return false
        if (notice.starts != null && notice.starts > notice.at) return false
        if (notice.ends != null && notice.ends < previous.notice.at) return false
        val sameStations = notice.stationCodes.isNotEmpty() && notice.stationCodes == previous.notice.stationCodes
        val sameDirection = directions == previous.directions ||
            directions != null && previous.directions != null && directions.containsAll(previous.directions)
        val specificRecoveryWithoutDirection = sameStations && directions == null &&
            notice.ends != null && notice.ends <= notice.at && notice.kindCode == previous.notice.kindCode
        val fullLineRecovery = notice.wholeLine && branch == null && notice.resolvedStatuses.size == 3
        val sameBranch = branch == previous.branch
        val sameNamedBranch = sameBranch && branch != null &&
            notice.stationCodes.isEmpty() && previous.notice.stationCodes.isEmpty()
        val sameIncident = (sameStations && sameBranch) || sameNamedBranch
        return if (fullLineRecovery) {
            directions == null || sameDirection
        } else {
            sameIncident && (sameDirection || specificRecoveryWithoutDirection)
        }
    }

    fun toIncident(leg: JourneyLeg, sourceName: String, now: Long, recovery: Notice?): TrafficIncident {
        // An end time can describe the resolved fault or bypass while the same notice still reports residual delays.
        val end = notice.ends.takeUnless { notice.residualDelay }
        val started = notice.starts?.let { it <= now } != false
        val ended = recovery != null || end?.let { it <= now } == true || notice.status == RailNoticeStatus.RESUMED
        val state = when {
            ended -> IncidentState.ENDED
            started && end != null && notice.operational -> IncidentState.CURRENT
            else -> IncidentState.UNKNOWN
        }
        val recent = now - notice.at < DAY_MILLIS
        val visible = recovery == null && notice.operational &&
            ((recent && (!ended || notice.status == RailNoticeStatus.RESUMED)) || state == IncidentState.CURRENT)
        return TrafficIncident(
            identity = notice.publicationId.copy(value = sha256(leg.id + "|" + notice.publicationId.value)),
            title = notice.title,
            description = notice.description,
            sourceName = sourceName,
            reportedAtMillis = notice.at,
            state = state,
            validUntilMillis = end?.takeIf { !ended },
            startsAtMillis = notice.starts,
            endedAtMillis = recovery?.ends?.takeIf { it in notice.at..recovery.at } ?: recovery?.at
                ?: end?.takeIf { it <= now } ?: notice.at.takeIf { notice.status == RailNoticeStatus.RESUMED },
            lineNotice = LineNoticeScope(leg.line, leg.direction, legId = leg.id),
            railNotice = RailNoticeDetails(notice.status, scope, visible, notice.publicationId),
        )
    }
}
