package com.hsk.transitboard

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hsk.transitboard.data.bus.FakeTransitSearchRepository
import com.hsk.transitboard.data.bus.GeoCoordinate
import com.hsk.transitboard.data.bus.SavedTransitPairRepository
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitSearchRepository
import com.hsk.transitboard.data.bus.TransitSearchResults
import com.hsk.transitboard.data.bus.TransitStopCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface SearchPage {
    data class Route(val route: TransitRouteCandidate, val anchor: TransitStopCandidate? = null) : SearchPage {
        var stops by mutableStateOf<List<TransitStopCandidate>?>(null)
    }
    data class Stop(val stop: TransitStopCandidate) : SearchPage
}

internal class SearchSession : ViewModel() {
    var input by mutableStateOf("")
        private set
    val pages = mutableStateListOf<SearchPage>()
    var returnToResults by mutableStateOf(false)
    val messages = SnackbarHostState()
    private var saving = false
    var recent by mutableStateOf(emptyList<String>())
        private set
    var results by mutableStateOf<TransitSearchResults?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    fun edit(value: String) {
        if (value.trim() != input.trim()) {
            results = null
            failed = false
        }
        input = value
    }

    fun recordQuery() {
        val query = input.trim()
        if (query.isNotEmpty()) recent = (listOf(query) + recent).distinct().take(5)
    }

    suspend fun search(repository: TransitSearchRepository, dispatcher: CoroutineDispatcher = Dispatchers.IO) {
        val query = input.trim()
        if (query.isEmpty() || results != null) return
        failed = false
        delay(300)
        try {
            val response = withContext(dispatcher) { repository.search(normalizeSearchInput(query)) }
            if (input.trim() == query) results = response
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (input.trim() == query) failed = true
        }
    }

    fun save(repository: SavedTransitPairRepository, pair: TransitRouteStopPair, remove: SavedTransitRouteStopPair?) {
        if (saving) return
        saving = true
        // A tab change should cancel live lookups, but should not interrupt a confirmed save.
        viewModelScope.launch {
            val message = try {
                withContext(Dispatchers.IO) {
                    if (remove == null) repository.upsertPair(pair) else repository.deletePair(remove.id)
                }
                if (remove == null) "도착 정보에 추가했어요" else "저장을 해제했어요"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "변경하지 못했어요. 다시 시도해 주세요."
            } finally {
                saving = false
            }
            messages.currentSnackbarData?.dismiss()
            messages.showSnackbar(message)
        }
    }
}

private val busNumber = Regex("""([가-힣a-zA-Z0-9-]*\d)\s*(?:번\s*(?:버스)?|버스)""")

internal fun normalizeSearchInput(input: String): String =
    busNumber.matchEntire(input.trim())?.groupValues?.get(1) ?: input.trim()

internal fun TransitStopCandidate.pairWith(route: TransitRouteCandidate) = TransitRouteStopPair(
    stopCity = city,
    stop = stop,
    routeCity = route.city,
    route = route.route,
    stopLocation = stopLocation,
)

internal typealias TogglePair = (TransitRouteStopPair, SavedTransitRouteStopPair?) -> Unit

@Composable
internal fun TransitSearchTab(
    session: SearchSession,
    repository: TransitSearchRepository,
    savedPairs: List<SavedTransitRouteStopPair>,
    savedPairRepository: SavedTransitPairRepository,
    currentLocation: GeoCoordinate?,
    lifecycle: Lifecycle,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    val holder = rememberSaveableStateHolder()
    val depth = session.pages.size
    val page = session.pages.lastOrNull()
    var removal by remember { mutableStateOf<SavedTransitRouteStopPair?>(null) }

    fun open(next: SearchPage) {
        focus.clearFocus()
        if (depth == 0) session.recordQuery()
        session.pages.add(next)
    }

    fun back() {
        focus.clearFocus()
        if (session.pages.isNotEmpty()) {
            holder.removeState(session.pages.size)
            session.pages.removeAt(session.pages.lastIndex)
        } else {
            session.edit("")
        }
    }

    LaunchedEffect(session.returnToResults) {
        if (session.returnToResults) {
            while (session.pages.isNotEmpty()) back()
            session.returnToResults = false
        }
    }

    val toggle: TogglePair = { pair, saved ->
        if (saved == null) session.save(savedPairRepository, pair, null) else removal = saved
    }
    BackHandler(enabled = page != null || session.input.isNotEmpty(), onBack = ::back)

    val colors = MaterialTheme.colorScheme.copy(
        primary = SearchBlue, onPrimary = Color.White, surface = Color.White,
        onSurface = SearchInk, onSurfaceVariant = SearchMuted, outlineVariant = SearchLine,
        surfaceContainer = SearchLight, surfaceContainerHigh = SearchLight,
    )
    MaterialTheme(colorScheme = colors) {
        Surface(modifier.fillMaxSize().imePadding()) {
            Box {
                holder.SaveableStateProvider(depth) {
                    when (page) {
                        null -> {
                            var retry by remember { mutableStateOf(false) }
                            LaunchedEffect(session.input.trim(), retry, repository) { session.search(repository) }
                            SearchHome(
                                session, savedPairs, currentLocation, repository is FakeTransitSearchRepository,
                                onRetry = { retry = !retry }, onOpen = ::open,
                            )
                        }
                        is SearchPage.Route -> RouteDetail(
                            page, repository, lifecycle, savedPairs, toggle, ::open, ::back,
                        )
                        is SearchPage.Stop -> StopDetail(
                            page.stop, repository, savedPairs, toggle, ::open, ::back,
                        )
                    }
                }
                SnackbarHost(session.messages, Modifier.align(Alignment.BottomCenter).padding(8.dp))
            }
        }

        removal?.let { saved ->
            AlertDialog(
                onDismissRequest = { removal = null },
                title = { Text("저장을 해제할까요?") },
                text = {
                    val stopName = saved.stop.displayName ?: saved.stop.displayId
                    Text("$stopName · ${routeDisplayNumber(saved.route.routeNumber.value)}번을 도착 정보에서 제외합니다.")
                },
                confirmButton = {
                    TextButton(onClick = {
                        removal = null
                        session.save(savedPairRepository, saved.pair, saved)
                    }) { Text("저장 해제", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { removal = null }) { Text("취소") } },
            )
        }
    }
}
