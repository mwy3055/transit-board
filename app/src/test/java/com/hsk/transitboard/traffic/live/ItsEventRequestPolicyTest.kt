package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.traffic.*
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** All fetches are fakes. Scratch records are retained rather than cleaned up. */
class ItsEventRequestPolicyTest {
    private val f = TrafficTestFixtures
    private val day = 86_400_000L
    private val halfHour = 30 * 60_000L
    private fun directory() = Files.createTempDirectory("traffic-its-budget-").toFile()
    private fun legs() = f.journey().legs
    private fun response(selected: List<JourneyLeg> = legs()) = TrafficFeedResult(
        listOf(f.event(road = null, point = f.points.first())),
        coverage = selected.map { LegTrafficCoverage(it.id, TrafficCoverage.PARTIAL, "fixture") },
    )
    private fun attemptFiles(dir: File) = dir.listFiles().orEmpty().filter { it.name.startsWith("its-attempt-") }
    private fun cacheFiles(dir: File) = dir.listFiles().orEmpty().filter { it.name.startsWith("its-cache-") }
    private fun movedLegs() = legs().map { leg -> leg.copy(stops = leg.stops.map {
        it.copy(point = it.point?.let { p -> TrafficPoint(p.latitude + .1, p.longitude) })
    }) }

    @Test fun actualDefaultLimitStopsThe101stAttemptIncludingExplicitRefresh() = runTest {
        val dir = directory()
        val policy = ItsEventRequestPolicy(dir) { f.now }
        var calls = 0
        repeat(100) {
            val result = policy.query(legs(), force = true) { calls++; response() }
            assertEquals(it + 1, result.used)
            assertEquals(ItsPolicyReason.FRESH, result.reason)
        }
        val blocked = policy.query(legs(), force = true) { error("must not request") }
        assertEquals(ItsPolicyReason.LIMIT, blocked.reason)
        assertEquals(100, calls)
        assertEquals(100, attemptFiles(dir).size)
        assertEquals(100, blocked.used)
        // Reading a recent saved response is still allowed at the limit.
        assertEquals(ItsPolicyReason.REUSED, policy.query(legs()) { error("must reuse") }.reason)
    }

    @Test fun onlyAttemptsOlderThanTheRolling31DaysExpire() = runTest {
        var clock = f.now
        val policy = ItsEventRequestPolicy(directory(), ItsRequestLimits(maximum = 1)) { clock }
        policy.query(legs()) { response() }
        clock += 30 * day
        assertEquals(ItsPolicyReason.LIMIT, policy.query(legs(), true) { error("too early") }.reason)
        clock += day
        val renewed = policy.query(legs(), true) { response() }
        assertEquals(ItsPolicyReason.FRESH, renewed.reason)
        assertEquals(1, renewed.used)
    }

    @Test fun calendarMonthBoundaryDoesNotResetAnUnknownProviderPeriod() = runTest {
        var clock = parseTrafficTime("20261130235900")!!
        val dir = directory()
        ItsEventRequestPolicy(dir, ItsRequestLimits(maximum = 1)) { clock }.query(legs()) { response() }
        clock = parseTrafficTime("20261201000100")!!
        val restarted = ItsEventRequestPolicy(dir, ItsRequestLimits(maximum = 1)) { clock }
        assertEquals(ItsPolicyReason.LIMIT, restarted.query(legs(), true) { error("not a reset") }.reason)
    }

    @Test fun entryReusesFor30MinutesThenFetchesAgain() = runTest {
        var clock = f.now
        val policy = ItsEventRequestPolicy(directory()) { clock }
        var calls = 0
        policy.query(legs()) { calls++; response() }
        clock += halfHour - 1
        val cached = policy.query(legs()) { error("must reuse") }
        assertEquals(ItsPolicyReason.REUSED, cached.reason)
        assertEquals(f.now, cached.fetchedAtMillis)
        clock++
        assertEquals(ItsPolicyReason.FRESH, policy.query(legs()) { calls++; response() }.reason)
        assertEquals(2, calls)
    }

    @Test fun explicitRefreshBypassesReuseWithoutBypassingTheBudget() = runTest {
        val policy = ItsEventRequestPolicy(directory(), ItsRequestLimits(maximum = 2)) { f.now }
        policy.query(legs()) { response() }
        assertEquals(2, policy.query(legs(), true) { response() }.used)
        assertEquals(ItsPolicyReason.LIMIT, policy.query(legs(), true) { error("limited") }.reason)
    }

    @Test fun restartRetainsCacheUsageAndAllPreviousBytes() = runTest {
        val dir = directory()
        ItsEventRequestPolicy(dir) { f.now }.query(legs()) { response() }
        val original = dir.listFiles()!!.associate { it.name to it.readBytes().toList() }
        val restarted = ItsEventRequestPolicy(dir) { f.now + 1000 }
        assertEquals(1, restarted.query(legs()) { error("must reuse after restart") }.used)
        assertEquals(2, restarted.query(legs(), true) { response() }.used)
        original.forEach { (name, bytes) -> assertEquals(bytes, File(dir, name).readBytes().toList()) }
        assertEquals(2, attemptFiles(dir).size)
    }

    @Test fun equivalentScopeCanBeReusedForDifferentJourneyLegIds() = runTest {
        val policy = ItsEventRequestPolicy(directory()) { f.now }
        policy.query(legs()) { response() }
        val other = legs().map { it.copy(id = "different-leg") }
        val reused = policy.query(other) { error("same geographic query") }
        assertEquals(ItsPolicyReason.REUSED, reused.reason)
        assertEquals(listOf("different-leg"), reused.feed.coverage.map { it.legId })
        assertEquals(IncidentState.UNKNOWN, reused.feed.incidents.single().state)
        assertEquals(f.now, reused.fetchedAtMillis)
        assertNull(reused.feed.sourceUpdatedAtMillis)
    }

    @Test fun differentScopesShareOneServiceBudgetButDoNotShareResponses() = runTest {
        val dir = directory()
        val first = ItsEventRequestPolicy(dir, ItsRequestLimits(maximum = 2)) { f.now }
        first.query(legs()) { response() }
        val second = ItsEventRequestPolicy(dir, ItsRequestLimits(maximum = 2)) { f.now }
        val newArea = second.query(movedLegs()) { response(movedLegs()) }
        assertEquals(ItsPolicyReason.FRESH, newArea.reason)
        assertEquals(2, newArea.used)
        assertEquals(ItsPolicyReason.LIMIT, first.query(legs(), true) { error("shared budget") }.reason)
    }

    @Test fun failedRequestCountsAndAutomaticRetryWaitsWhileManualRetryCanProceed() = runTest {
        val dir = directory()
        val policy = ItsEventRequestPolicy(dir) { f.now }
        val failed = policy.query(legs()) { error("fake failure with no credentials") }
        assertEquals(ItsPolicyReason.FAILED, failed.reason)
        assertEquals(1, failed.used)
        assertEquals(ItsPolicyReason.BACKOFF, policy.query(legs()) { error("no auto retry") }.reason)
        assertEquals(2, policy.query(legs(), true) { response() }.used)
        assertEquals(2, attemptFiles(dir).size)
    }

    @Test fun cancellationAfterReservationNeverRefundsTheAttempt() = runTest {
        val dir = directory()
        val policy = ItsEventRequestPolicy(dir) { f.now }
        val started = CompletableDeferred<Unit>()
        val request = launch {
            policy.query(legs()) { started.complete(Unit); awaitCancellation() }
        }
        started.await()
        request.cancelAndJoin()
        val restarted = ItsEventRequestPolicy(dir) { f.now }
        val result = restarted.query(legs()) { error("cancelled request still counts") }
        assertEquals(ItsPolicyReason.BACKOFF, result.reason)
        assertEquals(1, result.used)
        assertEquals(1, attemptFiles(dir).size)
    }

    @Test fun simultaneousPoliciesCoalesceTheSameAutomaticQuery() = runTest {
        val dir = directory()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val first = async {
            ItsEventRequestPolicy(dir) { f.now }.query(legs()) {
                calls++; started.complete(Unit); release.await(); response()
            }
        }
        started.await()
        val second = async {
            ItsEventRequestPolicy(dir) { f.now }.query(legs()) { calls++; response() }
        }
        release.complete(Unit)
        assertEquals(ItsPolicyReason.FRESH, first.await().reason)
        assertEquals(ItsPolicyReason.REUSED, second.await().reason)
        assertEquals(1, calls)
    }

    @Test fun corruptAttemptStopsNewRequestsAndPreservesBothGoodAndBadRecords() = runTest {
        val dir = directory()
        val policy = ItsEventRequestPolicy(dir) { f.now }
        policy.query(legs()) { response() }
        val bad = File(dir, "its-attempt-corrupt.json").apply { writeText("incomplete record") }
        val original = dir.listFiles()!!.associate { it.name to it.readBytes().toList() }
        val result = policy.query(legs(), true) { error("cannot establish usage") }
        assertEquals(ItsPolicyReason.RECORD_PROBLEM, result.reason)
        assertNull(result.used)
        assertEquals(IncidentState.UNKNOWN, result.feed.incidents.single().state)
        assertEquals("incomplete record", bad.readText())
        original.forEach { (name, bytes) -> assertEquals(bytes, File(dir, name).readBytes().toList()) }
    }

    @Test fun corruptNewestCacheIsPreservedAndOlderVerifiedSnapshotIsReused() = runTest {
        var clock = f.now
        val dir = directory()
        val policy = ItsEventRequestPolicy(dir) { clock }
        policy.query(legs()) { response() }
        val valid = cacheFiles(dir).single()
        val hash = valid.name.removePrefix("its-cache-").substringBefore("-")
        clock++
        val invalid = File(dir, "its-cache-" + hash + "-" + clock + "-" + UUID.randomUUID() + ".json")
            .apply { writeText("invalid cache") }
        val result = policy.query(legs()) { error("use older valid cache") }
        assertEquals(ItsPolicyReason.REUSED, result.reason)
        assertEquals(f.now, result.fetchedAtMillis)
        assertEquals("invalid cache", invalid.readText())
        assertEquals(1, attemptFiles(dir).size)
    }

    @Test fun failedFreshFetchRetainsOriginalServerTimeAndMarksOldEventsUnconfirmed() = runTest {
        var clock = f.now
        val policy = ItsEventRequestPolicy(directory()) { clock }
        policy.query(legs()) { response() }
        clock += halfHour
        val failed = policy.query(legs()) { error("new fetch failed") }
        assertEquals(ItsPolicyReason.FAILED, failed.reason)
        assertEquals(f.now, failed.fetchedAtMillis)
        assertEquals(IncidentState.UNKNOWN, failed.feed.incidents.single().state)
        assertEquals(2, failed.used)
    }

    @Test fun clockRollbackStopsRequestsWithoutDiscardingTheJournal() = runTest {
        var clock = f.now
        val dir = directory()
        val policy = ItsEventRequestPolicy(dir) { clock }
        policy.query(legs()) { response() }
        clock -= 60_001
        val result = policy.query(legs(), true) { error("clock invalid") }
        assertEquals(ItsPolicyReason.CLOCK, result.reason)
        assertEquals(1, attemptFiles(dir).size)
    }

    @Test fun missingCoordinatesDoNotReserveOrFetch() = runTest {
        val dir = directory()
        val selected = legs().map { leg -> leg.copy(stops = leg.stops.map { it.copy(point = null) }) }
        val result = ItsEventRequestPolicy(dir) { f.now }.query(selected) { error("no area") }
        assertEquals(ItsPolicyReason.NO_POINTS, result.reason)
        assertTrue(attemptFiles(dir).isEmpty())
    }

    @Test fun storagePathThatIsNotADirectoryFailsClosedWithoutChangingItsContents() = runTest {
        val file = File(directory(), "preserved-file").apply { writeText("keep this content") }
        val result = ItsEventRequestPolicy(file) { f.now }.query(legs()) { error("storage unavailable") }
        assertEquals(ItsPolicyReason.RECORD_PROBLEM, result.reason)
        assertEquals("keep this content", file.readText())
    }

    @Test fun limitsCannotExceed100OrUseAShorterWindow() {
        assertThrows(IllegalArgumentException::class.java) { ItsRequestLimits(maximum = 101) }
        assertThrows(IllegalArgumentException::class.java) { ItsRequestLimits(windowMillis = 30 * day) }
    }
}
