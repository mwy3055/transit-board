package com.hsk.transitboard.traffic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope

enum class TrafficCoverage { AVAILABLE, PARTIAL, UNAVAILABLE }
data class LegTrafficCoverage(val legId: String, val status: TrafficCoverage, val detail: String)
data class TrafficSourceFailure(val source: String, val message: String)

data class TrafficFeedResult(
    val incidents: List<TrafficIncident>,
    val roads: List<JourneyRoadAssignment> = emptyList(),
    val coverage: List<LegTrafficCoverage>,
    val sourceUpdatedAtMillis: Long? = null,
)

/** An adapter must supply normalized, versioned evidence. Empty data is not proof of normal traffic. */
interface JourneyTrafficFeed {
    val name: String
    fun supports(leg: JourneyLeg): Boolean
    suspend fun query(legs: List<JourneyLeg>): TrafficFeedResult
}

enum class TrafficFetchOutcome { LOADED, PARTIAL, UNAVAILABLE, FAILED }
data class JourneyTrafficReport(
    val requestKey: String,
    val queriedAtMillis: Long,
    val assessment: TrafficAssessment,
    val coverage: List<LegTrafficCoverage>,
    val failures: List<TrafficSourceFailure>,
    val outcome: TrafficFetchOutcome,
    val sourceUpdatedAtMillis: Long? = null,
)

interface JourneyTrafficRepository {
    suspend fun query(journey: SavedJourney): JourneyTrafficReport
}

class DefaultJourneyTrafficRepository(
    private val feeds: List<JourneyTrafficFeed> = emptyList(),
    private val assessor: JourneyTrafficAssessor = JourneyTrafficAssessor(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : JourneyTrafficRepository {
    override suspend fun query(journey: SavedJourney): JourneyTrafficReport = supervisorScope {
        val relevant = feeds.mapNotNull { feed ->
            val legs = journey.legs.filter(feed::supports)
            if (legs.isEmpty()) null else feed to legs
        }
        val responses = relevant.map { (feed, legs) ->
            async {
                try {
                    FeedResponse(feed.name, feed.query(legs))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    // Do not expose an exception message: network exceptions may contain credential URLs.
                    FeedResponse(feed.name, failure = TrafficSourceFailure(feed.name, "정보를 조회하지 못했습니다."))
                }
            }
        }.map { it.await() }
        val successful = responses.mapNotNull { it.result }
        val failures = responses.mapNotNull { it.failure }
        val queriedAt = nowMillis()
        val assessment = assessor.assess(
            journey, successful.flatMap { it.incidents }, successful.flatMap { it.roads }, queriedAt,
        )
        val coverage = journey.legs.map { leg ->
            val supplied = successful.flatMap { it.coverage }.filter { it.legId == leg.id }
            val invalidRoads = assessment.roadChecks.any { it.assignment.overlaps(leg) && !it.usable }
            when {
                invalidRoads -> LegTrafficCoverage(leg.id, TrafficCoverage.PARTIAL, "도로 연결이 확인되지 않은 구간이 있습니다.")
                supplied.any { it.status == TrafficCoverage.AVAILABLE } -> LegTrafficCoverage(leg.id, TrafficCoverage.AVAILABLE, "제공 자료를 조회했습니다.")
                supplied.any { it.status == TrafficCoverage.PARTIAL } -> LegTrafficCoverage(leg.id, TrafficCoverage.PARTIAL, "일부 구간의 정보가 제공되지 않습니다.")
                else -> LegTrafficCoverage(leg.id, TrafficCoverage.UNAVAILABLE, "이 구간의 정보를 제공하지 않습니다.")
            }
        }
        val outcome = when {
            relevant.isNotEmpty() && successful.isEmpty() -> TrafficFetchOutcome.FAILED
            coverage.all { it.status == TrafficCoverage.UNAVAILABLE } -> TrafficFetchOutcome.UNAVAILABLE
            failures.isNotEmpty() || coverage.any { it.status != TrafficCoverage.AVAILABLE } -> TrafficFetchOutcome.PARTIAL
            else -> TrafficFetchOutcome.LOADED
        }
        JourneyTrafficReport(
            requestKey = journey.requestKey(), queriedAtMillis = queriedAt,
            assessment = assessment, coverage = coverage, failures = failures, outcome = outcome,
            sourceUpdatedAtMillis = successful.mapNotNull { it.sourceUpdatedAtMillis }.minOrNull(),
        )
    }

    private data class FeedResponse(
        val name: String,
        val result: TrafficFeedResult? = null,
        val failure: TrafficSourceFailure? = null,
    )
}
