package com.hsk.transitboard.traffic

internal object TrafficTestFixtures {
    const val now = 1_800_000_000_000L
    val line = TransitIdentity("seoul", "100100073")
    val points = listOf(TrafficPoint(37.53529, 127.00616), TrafficPoint(37.53432, 127.00690))
    val pattern = JourneyLinePattern(
        line, "470", JourneyMode.BUS, "서울", "south", "안골마을 방면", "line-v1",
        listOf(
            JourneyStop(TransitIdentity("seoul", "A"), "정류장 A", 1, points.first()),
            JourneyStop(TransitIdentity("seoul", "virtual"), "미정차", 2, points.first(), false),
            JourneyStop(TransitIdentity("seoul", "B"), "정류장 B", 3, points.last()),
            JourneyStop(TransitIdentity("seoul", "A"), "정류장 A", 4, points.first()),
        ),
    )
    fun journey(id: String = "trip", revision: Long = 1): SavedJourney =
        SavedJourney(id, "예시 경로", listOf(pattern.selectLeg(1, 3, "leg")), revision, now - 1000, now)
    fun assignment(level: RoadLevel = RoadLevel.SURFACE): JourneyRoadAssignment {
        val source = RoadLink(RoadKey("bis", "1020038600", "old"), "1020025400", "1020019500", RoadLevel.SURFACE, points)
        val target = RoadLink(RoadKey("standard", "1020038600", "new"), "1020025402", "1020019502", level, points)
        val mapping = OfficialRoadCrosswalk(source.key, target.key, source.fromNode, source.toNode,
            target.fromNode, target.toNode, "검증용 예시 연결표", "fixture://crosswalk")
        return JourneyRoadAssignment(line, "line-v1", "south", 1, 3, source, target, mapping)
    }
    fun event(
        road: RoadKey? = assignment().target.key,
        notice: LineNoticeScope? = null,
        state: IncidentState = IncidentState.CURRENT,
        expires: Long? = now + 60_000,
        point: TrafficPoint? = null,
    ): TrafficIncident = TrafficIncident(
        TransitIdentity("source", "event"), "사고 안내", "예시 사건", "예시 출처",
        now - 1000, state, expires, road = road, lineNotice = notice, point = point,
    )
    fun report(journey: SavedJourney, at: Long = now, outcome: TrafficFetchOutcome = TrafficFetchOutcome.LOADED): JourneyTrafficReport =
        JourneyTrafficReport(journey.requestKey(), at, TrafficAssessment(emptyList(), emptyList(), emptyList(), emptyList()),
            journey.legs.map { LegTrafficCoverage(it.id, TrafficCoverage.AVAILABLE, "fixture") }, emptyList(), outcome)
}
