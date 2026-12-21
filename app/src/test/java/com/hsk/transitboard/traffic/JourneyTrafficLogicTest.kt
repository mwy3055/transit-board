package com.hsk.transitboard.traffic

import java.nio.file.Path
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.CleanupMode
import org.junit.jupiter.api.io.TempDir

class JourneyTrafficLogicTest {
    private val f = TrafficTestFixtures

    @Test fun repeatedStopOccurrencesRemainDistinct() {
        val leg = f.pattern.selectLeg(1, 4)
        assertEquals(2, leg.stops.count { it.identity.value == "A" })
        assertEquals(listOf(1, 2, 3, 4), leg.stops.map { it.order })
        assertEquals("정류장 A · 2번째 방문", f.pattern.stopChoiceLabel(leg.alighting))
    }

    @Test fun virtualStopsCannotBeBoardedButRemainInThePath() {
        assertThrows(IllegalArgumentException::class.java) { f.pattern.selectLeg(2, 3) }
        assertEquals(listOf(1, 2, 3), f.pattern.selectLeg(1, 3).stops.map { it.order })
        assertFalse(f.pattern.boardingChoices().any { it.order == 2 })
    }

    @Test fun oppositeOrderAndUnknownStopsCannotBeSelected() {
        assertThrows(IllegalArgumentException::class.java) { f.pattern.selectLeg(3, 1) }
        assertThrows(IllegalArgumentException::class.java) { f.pattern.selectLeg(1, 99) }
    }

    @Test fun directionAndSourceRevisionInvalidateCachedResults() {
        val original = f.journey()
        val otherDirection = original.copy(legs = original.legs.map { it.copy(direction = "north") })
        val otherRevision = original.copy(legs = original.legs.map { it.copy(sourceRevision = "v2") })
        assertNotEquals(original.requestKey(), otherDirection.requestKey())
        assertNotEquals(original.requestKey(), otherRevision.requestKey())
    }

    @Test fun hannamGradeConflictNeverBecomesAnOnRouteIncident() {
        val assignment = f.assignment(RoadLevel.ELEVATED)
        val result = JourneyTrafficAssessor().assess(f.journey(), listOf(f.event()), listOf(assignment), f.now)
        assertTrue(result.related.isEmpty())
        assertEquals(TrafficRelevance.NEARBY, result.nearby.single().relevance)
        assertTrue(result.roadChecks.single().problems.contains(RoadRejection.LEVEL_CONFLICT))
    }

    @Test fun identicalNumbersAcrossNetworksDoNotReplaceAnOfficialCrosswalk() {
        val assignment = f.assignment().copy(crosswalk = null)
        val result = JourneyTrafficAssessor().assess(f.journey(), listOf(f.event()), listOf(assignment), f.now)
        assertTrue(result.related.isEmpty())
        assertTrue(result.roadChecks.single().problems.contains(RoadRejection.MISSING_CROSSWALK))
    }

    @Test fun unknownRoadLevelCannotBecomeAnOnRouteIncident() {
        val assignment = f.assignment(RoadLevel.UNKNOWN)
        val result = JourneyTrafficAssessor().assess(f.journey(), listOf(f.event()), listOf(assignment), f.now)
        assertTrue(result.related.isEmpty())
        assertTrue(result.roadChecks.single().problems.contains(RoadRejection.UNKNOWN_LEVEL))
    }

    @Test fun matchingVersionedEvidenceCanAssociateARoadIncident() {
        val result = JourneyTrafficAssessor().assess(f.journey(), listOf(f.event()), listOf(f.assignment()), f.now)
        assertEquals(TrafficRelevance.ON_ROUTE, result.related.single().relevance)
        assertTrue(result.nearby.isEmpty())
    }

    @Test fun wrongNetworkNamespaceIsNotTheSameRoad() {
        val event = f.event(road = f.assignment().target.key.copy(provider = "another-provider"))
        val result = JourneyTrafficAssessor().assess(f.journey(), listOf(event), listOf(f.assignment()), f.now)
        assertTrue(result.related.isEmpty() && result.nearby.isEmpty())
    }

    @Test fun staleCrosswalkAndChangedLineVersionAreRejected() {
        val assignment = f.assignment()
        val stale = assignment.copy(crosswalk = assignment.crosswalk!!.copy(
            target = assignment.target.key.copy(revision = "previous")))
        val changedLine = assignment.copy(lineRevision = "line-v0")
        assertTrue(RoadAssignmentValidator().assess(f.journey().legs.single(), listOf(stale))
            .single().problems.contains(RoadRejection.CROSSWALK_MISMATCH))
        assertTrue(RoadAssignmentValidator().assess(f.journey().legs.single(), listOf(changedLine))
            .single().problems.contains(RoadRejection.LINE_REVISION))
    }

    @Test fun reversedRoadGeometryAndNodeMismatchAreRejected() {
        val assignment = f.assignment()
        val reversed = assignment.copy(target = assignment.target.copy(points = f.points.reversed()))
        val changedNode = assignment.copy(target = assignment.target.copy(fromNode = "different"))
        assertTrue(RoadAssignmentValidator().assess(f.journey().legs.single(), listOf(reversed))
            .single().problems.contains(RoadRejection.DIRECTION_MISMATCH))
        assertTrue(RoadAssignmentValidator().assess(f.journey().legs.single(), listOf(changedNode))
            .single().problems.contains(RoadRejection.NODE_MISMATCH))
    }

    @Test fun multipleTargetsForOneRoadRemainAmbiguous() {
        val one = f.assignment()
        val twoTarget = one.target.copy(key = one.target.key.copy(id = "other-target"))
        val two = one.copy(target = twoTarget, crosswalk = one.crosswalk!!.copy(target = twoTarget.key))
        val result = RoadAssignmentValidator().assess(f.journey().legs.single(), listOf(one, two))
        assertTrue(result.all { RoadRejection.AMBIGUOUS_MAPPING in it.problems })
    }

    @Test fun disconnectedAdjacentRoadsAreRejected() {
        val one = f.assignment().copy(afterStopOrder = 2)
        val secondTarget = one.target.copy(key = one.target.key.copy(id = "next"), fromNode = "disconnected", toNode = "last")
        val two = one.copy(beforeStopOrder = 2, afterStopOrder = 3,
            source = one.source.copy(key = one.source.key.copy(id = "next")),
            target = secondTarget,
            crosswalk = null)
        val checks = RoadAssignmentValidator().assess(f.journey().legs.single(), listOf(one, two))
        assertTrue(checks.all { RoadRejection.BROKEN_CHAIN in it.problems })
    }

    @Test fun lineNoticeOnAnotherDirectionOrOutsideTheRiddenSpanIsNotRelated() {
        val wrongDirection = f.event(road = null, notice = LineNoticeScope(f.line, "north"))
        val outside = f.event(road = null, notice = LineNoticeScope(f.line, "south", 3, 4))
        for (row in listOf(wrongDirection, outside)) {
            assertTrue(JourneyTrafficAssessor().assess(f.journey(), listOf(row), emptyList(), f.now).related.isEmpty())
        }
    }

    @Test fun wholeLineNoticeIsNotPresentedAsAnObservedSegmentDelay() {
        val row = f.event(road = null, notice = LineNoticeScope(f.line))
        val item = JourneyTrafficAssessor().assess(f.journey(), listOf(row), emptyList(), f.now).related.single()
        assertEquals(TrafficRelevance.LINE_NOTICE, item.relevance)
        assertTrue(item.explanation.contains("별도 확인"))
    }

    @Test fun absentEndTimeDoesNotProveAnIncidentIsCurrent() {
        val unknown = f.event(expires = null)
        val result = JourneyTrafficAssessor().assess(f.journey(), listOf(unknown), listOf(f.assignment()), f.now)
        assertTrue(result.related.isEmpty())
        assertEquals("현재 상태 미확인", result.history.single().explanation)
    }

    @Test fun expiredEndedAndFutureNoticesAreKeptOutOfCurrentResults() {
        val examples = listOf(
            f.event(expires = f.now - 1),
            f.event(state = IncidentState.ENDED),
            f.event().copy(startsAtMillis = f.now + 1000),
            f.event().copy(reportedAtMillis = f.now + 1000),
            f.event().copy(endedAtMillis = f.now - 500),
        )
        examples.forEach { row ->
            val result = JourneyTrafficAssessor().assess(f.journey(), listOf(row), listOf(f.assignment()), f.now)
            assertTrue(result.related.isEmpty() && result.nearby.isEmpty())
            assertEquals(1, result.history.size)
        }
    }

    @Test fun aNewerResolutionSupersedesAnOlderActiveRecord() {
        val old = f.event()
        val resolved = old.copy(state = IncidentState.ENDED, reportedAtMillis = f.now)
        val result = JourneyTrafficAssessor().assess(f.journey(), listOf(old, resolved), listOf(f.assignment()), f.now)
        assertTrue(result.related.isEmpty())
        assertEquals(1, result.history.size)
    }

    @Test fun noProvidersMeansUnavailableRatherThanNormalTraffic() = runTest {
        val report = DefaultJourneyTrafficRepository(nowMillis = { f.now }).query(f.journey())
        assertEquals(TrafficFetchOutcome.UNAVAILABLE, report.outcome)
        assertTrue(report.coverage.all { it.status == TrafficCoverage.UNAVAILABLE })
    }

    @Test fun oneFailedProviderDoesNotHideOtherProvidersOrLeakCredentialUrls() = runTest {
        val good = object : JourneyTrafficFeed {
            override val name = "good"
            override fun supports(leg: JourneyLeg) = true
            override suspend fun query(legs: List<JourneyLeg>) = TrafficFeedResult(
                listOf(f.event(road = null, notice = LineNoticeScope(f.line))),
                coverage = legs.map { LegTrafficCoverage(it.id, TrafficCoverage.AVAILABLE, "fixture") })
        }
        val bad = object : JourneyTrafficFeed {
            override val name = "bad"
            override fun supports(leg: JourneyLeg) = true
            override suspend fun query(legs: List<JourneyLeg>): TrafficFeedResult =
                throw IllegalStateException("https://example.invalid?serviceKey=secret")
        }
        val report = DefaultJourneyTrafficRepository(listOf(good, bad), nowMillis = { f.now }).query(f.journey())
        assertEquals(TrafficFetchOutcome.PARTIAL, report.outcome)
        assertEquals(1, report.assessment.related.size)
        assertFalse(report.failures.toString().contains("secret"))
        assertEquals(TrafficFetchOutcome.FAILED,
            DefaultJourneyTrafficRepository(listOf(bad), nowMillis = { f.now }).query(f.journey()).outcome)
    }
}

class JourneyRevisionStoreTest {
    @TempDir(cleanup = CleanupMode.NEVER)
    lateinit var directory: Path

    private val f = TrafficTestFixtures

    @Test fun editsAppendAndPreserveAllPreviousRevisionBytes() = runTest {
        val store = FileJourneyRevisionStore(directory.toFile()) { f.now }
        val initial = store.save(f.journey().toDraft())
        val oldFiles = directory.toFile().listFiles()!!.associate { it.name to it.readBytes() }
        val edited = store.save(initial.toDraft().copy(name = "수정한 예시"), initial.revision)
        assertEquals(2, edited.revision)
        assertEquals(2, directory.toFile().listFiles()!!.size)
        oldFiles.forEach { (name, bytes) -> assertArrayEquals(bytes, directory.resolve(name).toFile().readBytes()) }
        assertEquals("수정한 예시", FileJourneyRevisionStore(directory.toFile()).load().journeys.single().name)
    }

    @Test fun staleEditorCannotOverwriteALaterRevision() = runTest {
        val store = FileJourneyRevisionStore(directory.toFile()) { f.now }
        val initial = store.save(f.journey().toDraft())
        store.save(initial.toDraft().copy(name = "first edit"), initial.revision)
        val failure = runCatching { store.save(initial.toDraft().copy(name = "stale edit"), initial.revision) }.exceptionOrNull()
        assertInstanceOf(JourneyRevisionConflict::class.java, failure)
        assertEquals("first edit", store.load().journeys.single().name)
        assertEquals(2, directory.toFile().listFiles()!!.size)
    }

    @Test fun unreadableRecordsAreRetainedAndBlockUnsafeEdits() = runTest {
        val store = FileJourneyRevisionStore(directory.toFile()) { f.now }
        val initial = store.save(f.journey().toDraft())
        val damaged = directory.resolve("journey-damaged.json").toFile()
        check(damaged.createNewFile())
        damaged.outputStream().use { it.write("incomplete record".toByteArray()) }
        val before = damaged.readBytes()
        val snapshot = store.load()
        assertEquals(1, snapshot.problems.size)
        assertEquals(initial, snapshot.journeys.single())
        val failure = runCatching { store.save(initial.toDraft().copy(name = "edit"), initial.revision) }.exceptionOrNull()
        assertInstanceOf(JourneyStorageNeedsAttention::class.java, failure)
        assertArrayEquals(before, damaged.readBytes())
    }

    @Test fun twoRepositoryInstancesCannotBothCommitTheSameExpectedRevision() = runTest {
        val firstStore = FileJourneyRevisionStore(directory.toFile()) { f.now }
        val secondStore = FileJourneyRevisionStore(directory.toFile()) { f.now }
        val initial = firstStore.save(f.journey().toDraft())
        val attempts = listOf(firstStore, secondStore).mapIndexed { i, store ->
            async { runCatching { store.save(initial.toDraft().copy(name = "edit " + i), initial.revision) } }
        }.map { it.await() }
        assertEquals(1, attempts.count { it.isSuccess })
        assertEquals(1, attempts.count { it.exceptionOrNull() is JourneyRevisionConflict })
        assertEquals(2, firstStore.load().journeys.single().revision)
    }
}
