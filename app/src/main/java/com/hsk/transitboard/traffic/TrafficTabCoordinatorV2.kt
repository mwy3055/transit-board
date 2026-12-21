package com.hsk.transitboard.traffic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class TrafficTabState(
    val journey: SavedJourney? = null,
    val report: JourneyTrafficReport? = null,
    val loading: Boolean = false,
    val lastAttemptAtMillis: Long? = null,
    val error: String? = null,
)

/**
 * UI-thread coordinator: entry, selection, edited revision and explicit refresh are the only
 * query triggers. There is no periodic loop. Request generation prevents late response leakage.
 */
class TrafficTabCoordinator(
    private val scope: CoroutineScope,
    private val repository: JourneyTrafficRepository,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val mutable = MutableStateFlow(TrafficTabState())
    val state: StateFlow<TrafficTabState> = mutable.asStateFlow()
    private val snapshots = mutableMapOf<String, JourneyTrafficReport>()
    private var visible = false
    private var generation = 0L
    private var request: Job? = null

    fun onTabOpened(journey: SavedJourney?) {
        val same = mutable.value.journey?.requestKey() == journey?.requestKey()
        if (visible && same) return
        visible = true
        select(journey)
    }

    fun onJourneySelected(journey: SavedJourney?) {
        if (mutable.value.journey?.requestKey() == journey?.requestKey()) return
        select(journey)
    }

    fun refresh() {
        if (!visible || request?.isActive == true) return
        mutable.value.journey?.let { load(it, force = true) }
    }

    fun onTabClosed() {
        visible = false
        generation += 1
        request?.cancel()
        request = null
        mutable.value = mutable.value.copy(loading = false)
    }

    private fun select(journey: SavedJourney?) {
        generation += 1
        request?.cancel()
        request = null
        mutable.value = TrafficTabState(journey = journey, report = journey?.let { snapshots[it.requestKey()] })
        if (visible && journey != null) load(journey)
    }

    private fun load(journey: SavedJourney, force: Boolean = false) {
        generation += 1
        val ticket = generation
        val key = journey.requestKey()
        mutable.value = mutable.value.copy(loading = true, error = null, lastAttemptAtMillis = nowMillis())
        request = scope.launch {
            try {
                val result = if (force && repository is ExplicitJourneyTrafficRefresh) repository.queryFresh(journey)
                    else repository.query(journey)
                if (!visible || ticket != generation || mutable.value.journey?.requestKey() != key) return@launch
                check(result.requestKey == key) { "교통정보의 경로가 일치하지 않습니다." }
                if (result.outcome == TrafficFetchOutcome.FAILED) {
                    mutable.value = mutable.value.copy(loading = false, error = "새 정보를 조회하지 못했습니다.")
                } else {
                    snapshots[key] = result
                    mutable.value = mutable.value.copy(report = result, loading = false, error = null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (visible && ticket == generation && mutable.value.journey?.requestKey() == key) {
                    mutable.value = mutable.value.copy(loading = false, error = "새 정보를 조회하지 못했습니다.")
                }
            }
        }
    }
}
