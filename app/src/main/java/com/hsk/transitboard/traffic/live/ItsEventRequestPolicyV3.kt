package com.hsk.transitboard.traffic.live

import com.hsk.transitboard.traffic.*
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlin.coroutines.coroutineContext

private const val DAY = 86_400_000L

/** Reset date is unknown: a rolling 31-day app-local bound, not the provider's balance. */
data class ItsRequestLimits(
    val maximum: Int = 100,
    val windowMillis: Long = 31 * DAY,
    val reuseMillis: Long = 30 * 60_000L,
) {
    init { require(maximum in 1..100 && windowMillis >= 31 * DAY && reuseMillis >= 0) }
}

enum class ItsPolicyReason { FRESH, FRESH_NOT_SAVED, REUSED, LIMIT, BACKOFF, FAILED, RECORD_PROBLEM, CLOCK, NO_POINTS }

data class ItsPolicyResult(
    val feed: TrafficFeedResult,
    val fetchedAtMillis: Long?,
    val used: Int?,
    val maximum: Int,
    val reason: ItsPolicyReason,
)

/** Shared by the actual adapter and cache key; credentials and user journey names are absent. */
internal fun itsEventQueryParameters(legs: List<JourneyLeg>): Map<String, String>? {
    val p = legs.flatMap { it.stops }.mapNotNull { it.point }
    if (p.isEmpty()) return null
    return mapOf(
        "type" to "all", "eventType" to "all", "getType" to "xml",
        "minX" to (p.minOf { it.longitude } - .002).toString(),
        "maxX" to (p.maxOf { it.longitude } + .002).toString(),
        "minY" to (p.minOf { it.latitude } - .002).toString(),
        "maxY" to (p.maxOf { it.latitude } + .002).toString(),
    )
}

private fun scopeHash(parameters: Map<String, String>) = sha256("ITS:eventInfo:v1|" +
    parameters.toSortedMap().entries.joinToString("|") { it.key + "=" + it.value })

/**
 * Append-only attempt journal and public-event snapshots. One reservation is synced before
 * dispatch; failures and cancellation keep that reservation. No existing record is rewritten.
 * The single-process app shares the directory mutex across repository instances.
 */
class ItsEventRequestPolicy(
    private val directory: File,
    private val limits: ItsRequestLimits = ItsRequestLimits(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val lock = locks.getOrPut(directory.canonicalPath) { Mutex() }

    suspend fun query(
        legs: List<JourneyLeg>,
        force: Boolean = false,
        fetch: suspend () -> TrafficFeedResult,
    ): ItsPolicyResult {
        val parameters = itsEventQueryParameters(legs)
            ?: return fallback(legs, null, null, ItsPolicyReason.NO_POINTS)
        val hash = scopeHash(parameters)
        return lock.withLock {
            val now = nowMillis()
            require(now >= 0)
            val state = withContext(Dispatchers.IO) { readState(hash, now) }
            val used = state.attempts.count { it.atMillis > now - limits.windowMillis }
            val knownUsed = used.takeUnless { state.problem }
            val cache = state.snapshot
            if (state.problem) return@withLock fallback(legs, cache, null, ItsPolicyReason.RECORD_PROBLEM)
            if (state.attempts.any { it.atMillis > now + 60_000 }) {
                return@withLock fallback(legs, cache, knownUsed, ItsPolicyReason.CLOCK)
            }
            if (!force && cache != null && now - cache.fetchedAtMillis < limits.reuseMillis) {
                return@withLock fallback(legs, cache, used, ItsPolicyReason.REUSED)
            }
            if (used >= limits.maximum) return@withLock fallback(legs, cache, used, ItsPolicyReason.LIMIT)
            val recentAttempt = state.attempts.filter { it.queryHash == hash }.maxOfOrNull { it.atMillis }
            if (!force && recentAttempt != null && now - recentAttempt < limits.reuseMillis) {
                return@withLock fallback(legs, cache, used, ItsPolicyReason.BACKOFF)
            }

            try {
                withContext(NonCancellable + Dispatchers.IO) {
                    append("its-attempt-", ItsAttempt(atMillis = now, queryHash = hash))
                }
            } catch (_: Exception) {
                return@withLock fallback(legs, cache, null, ItsPolicyReason.RECORD_PROBLEM)
            }
            coroutineContext.ensureActive()
            val result = try { fetch() } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) {
                return@withLock fallback(legs, cache, used + 1, ItsPolicyReason.FAILED)
            }
            val receivedAt = nowMillis()
            val saved = try {
                require(result.roads.isEmpty() && result.coverage.any { it.status != TrafficCoverage.UNAVAILABLE })
                val snapshot = ItsSnapshot(hash, receivedAt, result.incidents.map(ItsStoredEvent::from))
                withContext(Dispatchers.IO) { append("its-cache-" + hash + "-" + receivedAt + "-", snapshot) }
                true
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { false }
            ItsPolicyResult(result, receivedAt, used + 1, limits.maximum,
                if (saved) ItsPolicyReason.FRESH else ItsPolicyReason.FRESH_NOT_SAVED)
        }
    }

    private fun fallback(
        legs: List<JourneyLeg>, snapshot: ItsSnapshot?, used: Int?, reason: ItsPolicyReason,
    ): ItsPolicyResult {
        // A saved event is evidence of what was reported then, not of current occurrence.
        val incidents = snapshot?.events.orEmpty().map { row ->
            val event = row.toIncident()
            event.copy(
                state = if (event.state == IncidentState.CURRENT) IncidentState.UNKNOWN else event.state,
                roadSnapshotAtMillis = snapshot?.fetchedAtMillis,
            )
        }
        val coverage = legs.map {
            LegTrafficCoverage(it.id, if (snapshot == null) TrafficCoverage.UNAVAILABLE else TrafficCoverage.PARTIAL,
                if (snapshot == null) "새 도로 정보를 조회하지 못했습니다." else "저장된 제보 · 현재 상태 미확인")
        }
        return ItsPolicyResult(TrafficFeedResult(incidents, coverage = coverage), snapshot?.fetchedAtMillis,
            used, limits.maximum, reason)
    }

    private fun readState(hash: String, now: Long): ItsStoredState {
        if (!directory.exists()) return ItsStoredState()
        if (!directory.isDirectory) return ItsStoredState(problem = true)
        val files = directory.listFiles() ?: return ItsStoredState(problem = true)
        val attempts = mutableListOf<ItsAttempt>()
        var problem = false
        files.filter { it.name.startsWith("its-attempt-") && it.extension == "json" }.forEach { file ->
            try {
                val attempt = read<ItsAttempt>(file)
                require(attempt.atMillis >= 0 && attempt.queryHash.matches(Regex("[a-f0-9]{64}")))
                attempts += attempt
            } catch (_: Exception) { problem = true }
        }
        val prefix = "its-cache-" + hash + "-"
        val candidates = files.filter { it.name.startsWith(prefix) && it.extension == "json" }
            .mapNotNull { file ->
                file.name.removePrefix(prefix).substringBefore("-").toLongOrNull()?.let { file to it }
            }.filter { it.second in 0..now }.sortedByDescending { it.second }
        var snapshot: ItsSnapshot? = null
        for ((file, timestamp) in candidates) {
            try {
                val value = read<ItsSnapshot>(file)
                require(value.queryHash == hash && value.fetchedAtMillis == timestamp)
                value.events.forEach { it.toIncident() }
                snapshot = value
                break
            } catch (_: Exception) { /* Retain invalid cache files and try an older valid snapshot. */ }
        }
        return ItsStoredState(attempts, snapshot, problem)
    }

    private inline fun <reified T> read(file: File): T {
        require(file.length() <= 16_000_000)
        val envelope = trafficJson.decodeFromString<ItsPolicyEnvelope>(file.readText(Charsets.UTF_8))
        require(envelope.schemaVersion == 1 && sha256(envelope.payload) == envelope.checksum)
        return trafficJson.decodeFromString<T>(envelope.payload)
    }

    private inline fun <reified T> append(prefix: String, record: T) {
        val payload = trafficJson.encodeToString(record)
        val encoded = trafficJson.encodeToString(ItsPolicyEnvelope(payload = payload, checksum = sha256(payload)))
        val bytes = encoded.toByteArray(Charsets.UTF_8)
        require(bytes.size <= 16_000_000)
        if (!directory.isDirectory && !directory.mkdirs()) error("호출 기록을 저장할 수 없습니다.")
        val target = File(directory, prefix + UUID.randomUUID() + ".json")
        check(target.createNewFile())
        FileOutputStream(target).use { output -> output.write(bytes); output.fd.sync() }
    }

    private companion object { val locks = ConcurrentHashMap<String, Mutex>() }
}

@Serializable
private data class ItsPolicyEnvelope(val schemaVersion: Int = 1, val payload: String, val checksum: String)
@Serializable
private data class ItsAttempt(val atMillis: Long, val queryHash: String)
@Serializable
private data class ItsSnapshot(val queryHash: String, val fetchedAtMillis: Long, val events: List<ItsStoredEvent>)
private data class ItsStoredState(
    val attempts: List<ItsAttempt> = emptyList(), val snapshot: ItsSnapshot? = null, val problem: Boolean = false,
)
@Serializable
private data class ItsStoredEvent(
    val identity: TransitIdentity, val title: String, val description: String, val sourceName: String,
    val reportedAt: Long, val state: String, val validUntil: Long?, val startsAt: Long?, val endedAt: Long?,
    val point: TrafficPoint?,
) {
    fun toIncident() = TrafficIncident(identity, title, description, sourceName, reportedAt,
        IncidentState.valueOf(state), validUntil, startsAt, endedAt, point = point)
    companion object {
        fun from(event: TrafficIncident): ItsStoredEvent {
            require(event.road == null && event.lineNotice == null)
            return ItsStoredEvent(event.identity, event.title, event.description, event.sourceName,
                event.reportedAtMillis, event.state.name, event.validUntilMillis, event.startsAtMillis,
                event.endedAtMillis, event.point)
        }
    }
}

internal class ManagedItsFeed(
    private val delegate: ItsIncidentFeed,
    private val policy: ItsEventRequestPolicy,
    private val configured: Boolean,
    private val force: Boolean,
) : JourneyTrafficFeed {
    override val name: String get() = delegate.name
    override fun supports(leg: JourneyLeg) = delegate.supports(leg)
    val observations = mutableListOf<SourceObservation>()
    override suspend fun query(legs: List<JourneyLeg>): TrafficFeedResult {
        if (!configured || itsEventQueryParameters(legs) == null) {
            return delegate.query(legs).also { observations += delegate.observations }
        }
        val result = policy.query(legs, force) { delegate.query(legs) }
        val cached = result.reason !in setOf(ItsPolicyReason.FRESH, ItsPolicyReason.FRESH_NOT_SAVED)
        val title = when (result.reason) {
            ItsPolicyReason.FRESH, ItsPolicyReason.FRESH_NOT_SAVED -> "도로 제보 · 서버 조회"
            ItsPolicyReason.REUSED -> "도로 제보 · 저장한 정보"
            ItsPolicyReason.LIMIT -> "도로 제보 · 앱 호출 한도 도달"
            ItsPolicyReason.BACKOFF -> "도로 제보 · 최근 요청 재사용"
            ItsPolicyReason.FAILED -> "도로 제보 · 새 조회 실패"
            ItsPolicyReason.RECORD_PROBLEM -> "도로 제보 · 호출 기록 확인 필요"
            ItsPolicyReason.CLOCK -> "도로 제보 · 기기 시각 확인 필요"
            ItsPolicyReason.NO_POINTS -> "도로 제보 · 좌표 없음"
        }
        val explanation = when (result.reason) {
            ItsPolicyReason.FRESH -> "서버 응답을 받았습니다."
            ItsPolicyReason.FRESH_NOT_SAVED -> "서버 응답을 받았지만 재사용할 정보를 저장하지 못했습니다."
            ItsPolicyReason.REUSED -> "호출 한도를 아끼기 위해 30분 안의 정보를 재사용합니다."
            ItsPolicyReason.LIMIT -> "최근 31일간 앱 요청 한도에 도달해 추가 서버 조회를 멈췄습니다."
            ItsPolicyReason.BACKOFF -> "최근 요청 후 30분 안에는 자동으로 다시 요청하지 않습니다. 수동 새로고침은 남은 한도 안에서 가능합니다."
            ItsPolicyReason.FAILED -> "이번 서버 조회에 실패했습니다."
            ItsPolicyReason.RECORD_PROBLEM -> "호출 기록을 읽거나 저장하지 못해 추가 요청을 멈췄습니다. 기존 기록은 보존됩니다."
            ItsPolicyReason.CLOCK -> "기기 시각이 이전 호출 기록보다 이릅니다. 추가 요청을 멈췄습니다."
            ItsPolicyReason.NO_POINTS -> "정류장 좌표가 없습니다."
        }
        val usage = result.used?.let { "최근 31일 앱 요청 " + it + "/" + result.maximum + "건" }
            ?: "앱 호출 횟수를 확인할 수 없습니다."
        val savedAt = result.fetchedAtMillis?.let(::formatTrafficTimeKst)
        val timestamp = savedAt?.let {
            "\n마지막 서버 조회 $it (한국시간)"
        }.orEmpty()
        observations += SourceObservation(title, explanation + timestamp + "\n" + usage)
        if (cached) {
            val detail = if (result.reason == ItsPolicyReason.REUSED && savedAt != null) {
                "$savedAt 저장본의 주변 제보를 표시해요."
            } else {
                explanation + (savedAt?.let { " $it 저장본을 표시해요." } ?: "")
            }
            observations += SourceObservation(
                if (result.reason == ItsPolicyReason.REUSED) "저장한 도로 제보" else title,
                detail,
                showInOverview = true,
            )
        } else {
            observations += delegate.observations
        }
        return result.feed
    }
}
