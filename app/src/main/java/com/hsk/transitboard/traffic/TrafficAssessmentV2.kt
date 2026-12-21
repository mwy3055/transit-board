package com.hsk.transitboard.traffic

import kotlin.math.*

data class RoadKey(val provider: String, val id: String, val revision: String) {
    init { require(provider.isNotBlank() && id.isNotBlank() && revision.isNotBlank()) }
}
enum class RoadLevel { SURFACE, ELEVATED, UNDERPASS, BRIDGE, TUNNEL, UNKNOWN }

data class RoadLink(
    val key: RoadKey,
    val fromNode: String,
    val toNode: String,
    val level: RoadLevel,
    val points: List<TrafficPoint>,
) {
    init {
        require(fromNode.isNotBlank() && toNode.isNotBlank())
        require(points.size >= 2)
    }
}

data class OfficialRoadCrosswalk(
    val source: RoadKey,
    val target: RoadKey,
    val sourceFromNode: String,
    val sourceToNode: String,
    val targetFromNode: String,
    val targetToNode: String,
    val publisher: String,
    val reference: String,
) {
    init { require(publisher.isNotBlank() && reference.isNotBlank()) }
}

/** Input from a versioned line/network adapter, not from user confirmation or numeric ID guessing. */
data class JourneyRoadAssignment(
    val line: TransitIdentity,
    val lineRevision: String,
    val direction: String,
    val beforeStopOrder: Int,
    val afterStopOrder: Int,
    val source: RoadLink,
    val target: RoadLink,
    val crosswalk: OfficialRoadCrosswalk? = null,
) {
    init { require(beforeStopOrder > 0 && afterStopOrder > beforeStopOrder) }
    fun overlaps(leg: JourneyLeg): Boolean =
        line == leg.line && direction == leg.direction &&
            beforeStopOrder < leg.alighting.order && afterStopOrder > leg.boarding.order
}

enum class RoadRejection {
    LINE_REVISION, MISSING_CROSSWALK, CROSSWALK_MISMATCH, NODE_MISMATCH,
    UNKNOWN_LEVEL, LEVEL_CONFLICT, GEOMETRY_MISMATCH, DIRECTION_MISMATCH,
    AMBIGUOUS_MAPPING, BROKEN_CHAIN,
}
data class RoadAssessment(val assignment: JourneyRoadAssignment, val problems: Set<RoadRejection>) {
    val usable: Boolean get() = problems.isEmpty()
}

/** Conservative initial tolerances; production adapters still need independent real-route validation. */
class RoadAssignmentValidator(
    private val endpointToleranceMeters: Double = 20.0,
    private val vertexToleranceMeters: Double = 30.0,
    private val maximumLengthRatio: Double = 1.3,
) {
    fun assess(leg: JourneyLeg, assignments: List<JourneyRoadAssignment>): List<RoadAssessment> {
        val candidates = assignments.filter { it.overlaps(leg) }
        val ambiguous = candidates.groupBy { it.source.key }
            .filterValues { group -> group.map { it.target.key }.distinct().size > 1 }.keys
        val assessed = candidates.map { assignment ->
            val problems = assessOne(leg, assignment).toMutableSet()
            if (assignment.source.key in ambiguous) problems += RoadRejection.AMBIGUOUS_MAPPING
            RoadAssessment(assignment, problems)
        }.toMutableList()
        // Compare adjacent ranges only when both records claim the same target network version.
        for (i in assessed.indices) for (j in (i + 1)..assessed.lastIndex) {
            val leftIndex: Int
            val rightIndex: Int
            if (assessed[i].assignment.afterStopOrder == assessed[j].assignment.beforeStopOrder) {
                leftIndex = i; rightIndex = j
            } else if (assessed[j].assignment.afterStopOrder == assessed[i].assignment.beforeStopOrder) {
                leftIndex = j; rightIndex = i
            } else continue
            val left = assessed[leftIndex].assignment.target
            val right = assessed[rightIndex].assignment.target
            if (left.key.provider == right.key.provider && left.key.revision == right.key.revision &&
                left.toNode != right.fromNode) {
                assessed[leftIndex] = assessed[leftIndex].copy(problems = assessed[leftIndex].problems + RoadRejection.BROKEN_CHAIN)
                assessed[rightIndex] = assessed[rightIndex].copy(problems = assessed[rightIndex].problems + RoadRejection.BROKEN_CHAIN)
            }
        }
        return assessed
    }

    private fun assessOne(leg: JourneyLeg, a: JourneyRoadAssignment): Set<RoadRejection> {
        val problems = mutableSetOf<RoadRejection>()
        if (a.lineRevision != leg.sourceRevision) problems += RoadRejection.LINE_REVISION
        val source = a.source
        val target = a.target
        if (source.key == target.key) {
            if (source.fromNode != target.fromNode || source.toNode != target.toNode) {
                problems += RoadRejection.NODE_MISMATCH
            }
        } else {
            val mapping = a.crosswalk
            if (mapping == null) problems += RoadRejection.MISSING_CROSSWALK
            else {
                if (mapping.source != source.key || mapping.target != target.key) {
                    problems += RoadRejection.CROSSWALK_MISMATCH
                }
                if (mapping.sourceFromNode != source.fromNode || mapping.sourceToNode != source.toNode ||
                    mapping.targetFromNode != target.fromNode || mapping.targetToNode != target.toNode) {
                    problems += RoadRejection.NODE_MISMATCH
                }
            }
        }
        if (source.level == RoadLevel.UNKNOWN || target.level == RoadLevel.UNKNOWN) {
            problems += RoadRejection.UNKNOWN_LEVEL
        } else if (source.level != target.level) problems += RoadRejection.LEVEL_CONFLICT

        val direct = meters(source.points.first(), target.points.first()) +
            meters(source.points.last(), target.points.last())
        val reverse = meters(source.points.first(), target.points.last()) +
            meters(source.points.last(), target.points.first())
        if (reverse + 1.0 < direct) problems += RoadRejection.DIRECTION_MISMATCH
        val sourceLength = source.points.zipWithNext().sumOf { (a, b) -> meters(a, b) }
        val targetLength = target.points.zipWithNext().sumOf { (a, b) -> meters(a, b) }
        if (min(sourceLength, targetLength) < 0.5 ||
            max(sourceLength, targetLength) / min(sourceLength, targetLength).coerceAtLeast(0.01) > maximumLengthRatio ||
            meters(source.points.first(), target.points.first()) > endpointToleranceMeters ||
            meters(source.points.last(), target.points.last()) > endpointToleranceMeters ||
            source.points.any { distanceToPath(it, target.points) > vertexToleranceMeters } ||
            target.points.any { distanceToPath(it, source.points) > vertexToleranceMeters }) {
            problems += RoadRejection.GEOMETRY_MISMATCH
        }
        return problems
    }
}

enum class IncidentState { CURRENT, ENDED, UNKNOWN }
data class LineNoticeScope(
    val line: TransitIdentity,
    val direction: String? = null,
    val fromStopOrder: Int? = null,
    val toStopOrder: Int? = null,
    val legId: String? = null,
) {
    init {
        require((fromStopOrder == null) == (toStopOrder == null))
        if (fromStopOrder != null && toStopOrder != null) require(fromStopOrder > 0 && toStopOrder > fromStopOrder)
    }
    fun overlaps(leg: JourneyLeg): Boolean =
        line == leg.line && (direction == null || direction == leg.direction) &&
            (legId == null || legId == leg.id) &&
            (fromStopOrder == null || toStopOrder == null ||
                (fromStopOrder < leg.alighting.order && toStopOrder > leg.boarding.order))
}

data class TrafficIncident(
    val identity: TransitIdentity,
    val title: String,
    val description: String,
    val sourceName: String,
    val reportedAtMillis: Long,
    val state: IncidentState,
    val validUntilMillis: Long? = null,
    val startsAtMillis: Long? = null,
    val endedAtMillis: Long? = null,
    val lineNotice: LineNoticeScope? = null,
    val road: RoadKey? = null,
    val point: TrafficPoint? = null,
    val railNotice: RailNoticeDetails? = null,
    val roadSnapshotAtMillis: Long? = null,
) {
    init {
        require(title.isNotBlank() && sourceName.isNotBlank() && reportedAtMillis >= 0)
        require(lineNotice != null || road != null || point != null)
    }
}

enum class TrafficRelevance { LINE_NOTICE, ON_ROUTE, NEARBY, HISTORY }
data class AssessedTrafficIncident(
    val incident: TrafficIncident,
    val relevance: TrafficRelevance,
    val legId: String?,
    val explanation: String,
)
data class TrafficAssessment(
    val related: List<AssessedTrafficIncident>,
    val nearby: List<AssessedTrafficIncident>,
    val history: List<AssessedTrafficIncident>,
    val roadChecks: List<RoadAssessment>,
)

class JourneyTrafficAssessor(
    private val roadValidator: RoadAssignmentValidator = RoadAssignmentValidator(),
    private val nearbyMeters: Double = BUS_ROAD_NOTICE_RADIUS_METERS,
) {
    fun assess(
        journey: SavedJourney,
        incidents: List<TrafficIncident>,
        assignments: List<JourneyRoadAssignment>,
        nowMillis: Long,
    ): TrafficAssessment {
        val checks = journey.legs.associateWith { roadValidator.assess(it, assignments) }
        val related = mutableListOf<AssessedTrafficIncident>()
        val nearby = mutableListOf<AssessedTrafficIncident>()
        val history = mutableListOf<AssessedTrafficIncident>()
        // Deduplicate an incident by provider identity; the most recently reported revision wins.
        val latest = incidents.groupBy { it.identity }.values.map { it.maxBy { row -> row.reportedAtMillis } }
        for (incident in latest.sortedByDescending { it.reportedAtMillis }) {
            val noticeLeg = journey.legs.firstOrNull { incident.lineNotice?.overlaps(it) == true }
            val roadLeg = journey.legs.firstOrNull { leg ->
                incident.lineNotice == null && checks.getValue(leg).any {
                    it.usable && it.assignment.target.key == incident.road
                }
            }
            val hasRoadCandidate = assignments.any { assignment ->
                journey.legs.any { assignment.overlaps(it) } &&
                    (assignment.target.key == incident.road || assignment.source.key == incident.road)
            }
            val geometricallyNearby = incident.point?.let { point ->
                journey.legs.any { leg ->
                    leg.stops.any { it.point?.let { location -> meters(point, location) <= nearbyMeters } == true } ||
                        assignments.filter { it.overlaps(leg) }
                            .any { distanceToPath(point, it.source.points) <= nearbyMeters }
                }
            } ?: false
            if (noticeLeg == null && roadLeg == null && !hasRoadCandidate && !geometricallyNearby) continue
            val current = incident.state == IncidentState.CURRENT && incident.endedAtMillis == null &&
                incident.validUntilMillis?.let { it >= nowMillis } == true &&
                incident.reportedAtMillis <= nowMillis &&
                (incident.startsAtMillis == null || incident.startsAtMillis <= nowMillis)
            val showRailNotice = noticeLeg != null && incident.railNotice?.showInOverview == true
            if (showRailNotice) {
                related += AssessedTrafficIncident(incident, TrafficRelevance.LINE_NOTICE, requireNotNull(noticeLeg).id,
                    requireNotNull(incident.railNotice).scope)
            } else if (!current) {
                val reason = when {
                    incident.state == IncidentState.ENDED || incident.endedAtMillis != null -> "종료된 안내"
                    incident.startsAtMillis != null && incident.startsAtMillis > nowMillis -> "시작 전 안내"
                    incident.validUntilMillis != null && incident.validUntilMillis < nowMillis -> "유효 시간이 지난 안내"
                    else -> "현재 상태 미확인"
                }
                history += AssessedTrafficIncident(incident, TrafficRelevance.HISTORY, noticeLeg?.id ?: roadLeg?.id, reason)
            } else if (noticeLeg != null) {
                related += AssessedTrafficIncident(incident, TrafficRelevance.LINE_NOTICE, noticeLeg.id,
                    if (incident.lineNotice?.fromStopOrder == null) "이용 노선의 안내 · 이용 구간 영향은 별도 확인"
                    else "이용 구간이 포함된 노선 안내")
            } else if (roadLeg != null) {
                related += AssessedTrafficIncident(incident, TrafficRelevance.ON_ROUTE, roadLeg.id,
                    "제공 자료에서 이용 구간과 연결된 도로 정보")
            } else {
                nearby += AssessedTrafficIncident(incident, TrafficRelevance.NEARBY, null, "이용 구간 영향 미확인")
            }
        }
        return TrafficAssessment(related, nearby, history, checks.values.flatten())
    }
}

internal fun meters(a: TrafficPoint, b: TrafficPoint): Double {
    val p1 = Math.toRadians(a.latitude)
    val p2 = Math.toRadians(b.latitude)
    val dLat = p2 - p1
    val dLon = Math.toRadians(b.longitude - a.longitude)
    val h = sin(dLat / 2).pow(2) + cos(p1) * cos(p2) * sin(dLon / 2).pow(2)
    return 6_371_000.0 * 2 * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

internal fun distanceToPath(point: TrafficPoint, path: List<TrafficPoint>): Double {
    if (path.isEmpty()) return Double.POSITIVE_INFINITY
    if (path.size == 1) return meters(point, path.first())
    val scale = cos(Math.toRadians(point.latitude))
    fun xy(p: TrafficPoint): Pair<Double, Double> =
        Math.toRadians(p.longitude - point.longitude) * 6_371_000.0 * scale to
            Math.toRadians(p.latitude - point.latitude) * 6_371_000.0
    return path.zipWithNext().minOf { (a, b) ->
        val (ax, ay) = xy(a)
        val (bx, by) = xy(b)
        val dx = bx - ax
        val dy = by - ay
        val denominator = dx * dx + dy * dy
        val t = if (denominator == 0.0) 0.0 else (-(ax * dx + ay * dy) / denominator).coerceIn(0.0, 1.0)
        hypot(ax + t * dx, ay + t * dy)
    }
}
