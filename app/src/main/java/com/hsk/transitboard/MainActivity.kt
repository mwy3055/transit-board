package com.hsk.transitboard

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hsk.transitboard.data.bus.BusArrivalBoard
import com.hsk.transitboard.data.bus.BusArrivalQuery
import com.hsk.transitboard.data.bus.BusArrivalRepository
import com.hsk.transitboard.data.bus.DefaultBusArrivalRepository
import com.hsk.transitboard.data.bus.DefaultSavedTransitPairRepository
import com.hsk.transitboard.data.bus.FakeTransitSearchRepository
import com.hsk.transitboard.data.bus.SavedTransitPairRepository
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.SeoulBusStopDataStore
import com.hsk.transitboard.data.bus.SeoulTransitSearchRepository
import com.hsk.transitboard.data.bus.TagoBusStopDataStore
import com.hsk.transitboard.data.bus.TransitBoardDatabase
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitSearchRepository
import com.hsk.transitboard.data.bus.TransitSearchResults
import com.hsk.transitboard.data.bus.TransitStopCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            val arrivalRepository = remember { LazyBusArrivalRepository(::createArrivalRepository) }
            val searchRepository = remember { createTransitSearchRepository() }
            val savedPairRepository = remember {
                createSavedTransitPairRepository(applicationContext)
            }

            TransitBoardTheme {
                TransitBoardHome(
                    arrivalRepository = arrivalRepository,
                    searchRepository = searchRepository,
                    savedPairRepository = savedPairRepository,
                )
            }
        }
    }
}

private fun createArrivalRepository(): BusArrivalRepository =
    DefaultBusArrivalRepository(
        seoulDataStore = BuildConfig.SEOUL_BUS_SERVICE_KEY
            .takeIf(String::isNotBlank)
            ?.let(::SeoulBusStopDataStore),
        tagoDataStore = BuildConfig.PUBLIC_DATA_SERVICE_KEY
            .takeIf(String::isNotBlank)
            ?.let(::TagoBusStopDataStore),
    )

private fun createTransitSearchRepository(): TransitSearchRepository =
    BuildConfig.SEOUL_BUS_SERVICE_KEY
        .takeIf(String::isNotBlank)
        ?.let(::SeoulTransitSearchRepository)
        ?: FakeTransitSearchRepository()

private fun createSavedTransitPairRepository(context: Context): SavedTransitPairRepository =
    DefaultSavedTransitPairRepository(
        dao = TransitBoardDatabase.getInstance(context).savedTransitPairDao(),
    )

@Composable
fun TransitBoardTheme(content: @Composable () -> Unit) {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
            content = content,
        )
    }
}

@Composable
private fun TransitBoardHome(
    arrivalRepository: BusArrivalRepository,
    searchRepository: TransitSearchRepository,
    savedPairRepository: SavedTransitPairRepository,
) {
    val scope = rememberCoroutineScope()
    var searchText by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf(TransitSearchResults.Empty) }
    var searchErrorMessage by remember { mutableStateOf<String?>(null) }
    var routePicker by remember { mutableStateOf<RouteStopPickerState?>(null) }
    var stopPicker by remember { mutableStateOf<StopRoutePickerState?>(null) }
    val selectedPairs by savedPairRepository.observePairs().collectAsState(initial = emptyList())
    val selectedPairIds = remember(selectedPairs) {
        selectedPairs.map { it.id }.toSet()
    }
    var refreshCount by remember { mutableIntStateOf(0) }
    var arrivalLoadCount by remember { mutableIntStateOf(0) }
    var observedArrivalPairIds by remember {
        mutableStateOf(emptySet<Long>())
    }
    var arrivalState by remember { mutableStateOf<ArrivalBoardsUiState>(ArrivalBoardsUiState.Idle) }

    LaunchedEffect(searchText) {
        if (searchText.isBlank()) {
            searchResults = TransitSearchResults.Empty
            searchErrorMessage = null
            routePicker = null
            stopPicker = null
            return@LaunchedEffect
        }

        delay(SEARCH_DEBOUNCE_MILLIS)
        runCatching {
            withContext(Dispatchers.IO) {
                searchRepository.search(searchText)
            }
        }.fold(
            onSuccess = {
                searchResults = it
                searchErrorMessage = null
            },
            onFailure = {
                searchResults = TransitSearchResults.Empty
                searchErrorMessage = it.toDisplayMessage()
            },
        )
        routePicker = null
        stopPicker = null
    }

    LaunchedEffect(selectedPairIds) {
        val previousPairIds = observedArrivalPairIds
        observedArrivalPairIds = selectedPairIds
        when {
            selectedPairIds.isEmpty() -> {
                arrivalState = ArrivalBoardsUiState.Idle
            }

            shouldReloadArrivalsForSelectionChange(
                previousPairIds = previousPairIds,
                currentPairIds = selectedPairIds,
            ) -> {
                arrivalLoadCount += 1
            }
        }
    }

    LaunchedEffect(arrivalLoadCount, refreshCount) {
        if (selectedPairs.isEmpty()) {
            arrivalState = ArrivalBoardsUiState.Idle
            return@LaunchedEffect
        }

        arrivalState = ArrivalBoardsUiState.Loading
        arrivalState = runCatching {
            withContext(Dispatchers.IO) {
                selectedPairs
                    .groupBy { it.stopCity to it.stop }
                    .map { (key, pairs) ->
                        arrivalRepository.getArrivals(
                            BusArrivalQuery(
                                city = key.first,
                                stop = key.second,
                                routes = pairs.map { it.route },
                                maxVehiclesPerRoute = 2,
                            ),
                        )
                    }
            }
        }.fold(
            onSuccess = ArrivalBoardsUiState::Loaded,
            onFailure = { ArrivalBoardsUiState.Failed(it) },
        )
    }

    fun clearSearch() {
        searchText = ""
        searchResults = TransitSearchResults.Empty
        searchErrorMessage = null
        routePicker = null
        stopPicker = null
    }

    fun addPair(
        pair: TransitRouteStopPair,
        onSaved: () -> Unit = {},
    ) {
        scope.launch {
            withContext(Dispatchers.IO) {
                savedPairRepository.upsertPair(pair)
            }
            searchErrorMessage = null
            onSaved()
        }
    }

    fun selectRoute(route: TransitRouteCandidate) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    searchRepository.getStopsForRoute(route)
                }
            }.fold(
                onSuccess = { stops ->
                    searchErrorMessage = null
                    routePicker = RouteStopPickerState(
                        route = route,
                        stops = stops,
                    )
                    stopPicker = null
                },
                onFailure = {
                    searchErrorMessage = it.toDisplayMessage()
                },
            )
        }
    }

    fun selectStop(stop: TransitStopCandidate) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    searchRepository.getRoutesForStop(stop)
                }
            }.fold(
                onSuccess = { routes ->
                    searchErrorMessage = null
                    stopPicker = StopRoutePickerState(
                        stop = stop,
                        routes = routes,
                    )
                    routePicker = null
                },
                onFailure = {
                    searchErrorMessage = it.toDisplayMessage()
                },
            )
        }
    }

    fun addRouteStopPair(
        picker: RouteStopPickerState,
        stop: TransitStopCandidate,
        onSaved: () -> Unit = {},
    ) {
        addPair(
            TransitRouteStopPair(
                stopCity = stop.city,
                stop = stop.stop,
                routeCity = picker.route.city,
                route = picker.route.route,
            ),
            onSaved = onSaved,
        )
    }

    fun addStopRoutePair(
        picker: StopRoutePickerState,
        route: TransitRouteCandidate,
        onSaved: () -> Unit = {},
    ) {
        addPair(
            TransitRouteStopPair(
                stopCity = picker.stop.city,
                stop = picker.stop.stop,
                routeCity = route.city,
                route = route.route,
            ),
            onSaved = onSaved,
        )
    }

    var selectedTabIndex by rememberSaveable {
        mutableIntStateOf(TransitHomeTab.Arrivals.ordinal)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                PrimaryTabRow(
                    modifier = Modifier.navigationBarsPadding(),
                    selectedTabIndex = selectedTabIndex,
                ) {
                    TransitHomeTab.entries.forEachIndexed { index, tab ->
                        Tab(
                            selected = selectedTabIndex == index,
                            onClick = { selectedTabIndex = index },
                            text = { Text(text = tab.label) },
                        )
                    }
                }
            }
        },
    ) { contentPadding ->
        when (TransitHomeTab.entries[selectedTabIndex]) {
            TransitHomeTab.Arrivals -> ArrivalTabContent(
                modifier = Modifier.padding(contentPadding),
                pairs = selectedPairs,
                arrivalState = arrivalState,
                onRefresh = { refreshCount += 1 },
                onReorderRoutes = { reorderedPairs ->
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            savedPairRepository.reorderPairs(reorderedPairs)
                        }
                    }
                },
                onRemove = { pair ->
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            savedPairRepository.deletePair(pair.id)
                        }
                    }
                },
            )

            TransitHomeTab.Add -> AddPairTabContent(
                modifier = Modifier.padding(contentPadding),
                searchText = searchText,
                searchResults = searchResults,
                searchErrorMessage = searchErrorMessage,
                routePicker = routePicker,
                stopPicker = stopPicker,
                onSearchTextChange = { searchText = it },
                onClearSearch = ::clearSearch,
                onRouteSelected = ::selectRoute,
                onStopSelected = ::selectStop,
                onClearRoutePicker = { routePicker = null },
                onClearStopPicker = { stopPicker = null },
                onRouteStopSelected = ::addRouteStopPair,
                onStopRouteSelected = ::addStopRoutePair,
            )
        }
    }
}

internal fun shouldReloadArrivalsForSelectionChange(
    previousPairIds: Set<Long>,
    currentPairIds: Set<Long>,
): Boolean =
    currentPairIds.isNotEmpty() &&
        (
            previousPairIds.isEmpty() ||
                currentPairIds.any { pairId -> pairId !in previousPairIds }
            )

@Composable
private fun AddPairTabContent(
    searchText: String,
    searchResults: TransitSearchResults,
    searchErrorMessage: String?,
    routePicker: RouteStopPickerState?,
    stopPicker: StopRoutePickerState?,
    onSearchTextChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onRouteSelected: (TransitRouteCandidate) -> Unit,
    onStopSelected: (TransitStopCandidate) -> Unit,
    onClearRoutePicker: () -> Unit,
    onClearStopPicker: () -> Unit,
    onRouteStopSelected: (RouteStopPickerState, TransitStopCandidate, () -> Unit) -> Unit,
    onStopRouteSelected: (StopRoutePickerState, TransitRouteCandidate, () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "정류장과 노선 추가",
            style = MaterialTheme.typography.titleLarge,
        )
        TextField(
            modifier = Modifier.fillMaxWidth(),
            value = searchText,
            onValueChange = onSearchTextChange,
            label = { Text("정류장명, 정류장번호, 노선번호") },
            singleLine = true,
            trailingIcon = {
                if (searchText.isNotEmpty()) {
                    IconButton(
                        modifier = Modifier.semantics {
                            contentDescription = "검색어 지우기"
                        },
                        onClick = onClearSearch,
                    ) {
                        Text(text = "X")
                    }
                }
            },
        )

        SearchHelpText(searchText = searchText)
        searchErrorMessage?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
            )
        }

        SearchResultsContent(
            searchText = searchText,
            results = searchResults,
            onRouteSelected = onRouteSelected,
            onStopSelected = onStopSelected,
        )
    }

    routePicker?.let { picker ->
        RouteStopPickerSheet(
            state = picker,
            onDismiss = onClearRoutePicker,
            onStopSelected = { stop ->
                onRouteStopSelected(picker, stop, onClearRoutePicker)
            },
        )
    }

    stopPicker?.let { picker ->
        StopRoutePickerSheet(
            state = picker,
            onDismiss = onClearStopPicker,
            onRouteSelected = { route ->
                onStopRouteSelected(picker, route, onClearStopPicker)
            },
        )
    }
}

@Composable
private fun SearchHelpText(searchText: String) {
    if (searchText.isBlank()) {
        Text(text = "예: 104, 09168, 삼양")
    }
}

@Composable
private fun SearchResultsContent(
    searchText: String,
    results: TransitSearchResults,
    onRouteSelected: (TransitRouteCandidate) -> Unit,
    onStopSelected: (TransitStopCandidate) -> Unit,
) {
    if (results.routes.isEmpty() && results.stops.isEmpty()) {
        if (searchText.isNotBlank()) {
            Text(text = "검색 결과 없음")
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (results.routes.isNotEmpty()) {
            val routeLabels = routeCandidateLabels(results.routes)
            Text(text = "노선 후보", style = MaterialTheme.typography.titleMedium)
            results.routes.forEachIndexed { index, route ->
                CandidateListItem(
                    label = routeLabels[index],
                    secondary = route.city.displayName,
                    action = "정류장 선택",
                    onClick = { onRouteSelected(route) },
                )
            }
        }

        if (results.stops.isNotEmpty()) {
            Text(text = "정류장 후보", style = MaterialTheme.typography.titleMedium)
            results.stops.forEach { stop ->
                CandidateListItem(
                    label = "${stop.displayName} (${stop.stop.displayId})",
                    secondary = stop.searchResultSecondaryText(),
                    action = "노선 선택",
                    onClick = { onStopSelected(stop) },
                )
            }
        }
    }
}

@Composable
private fun CandidateListItem(
    label: String,
    secondary: String,
    action: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = label, style = MaterialTheme.typography.titleMedium)
            Text(text = secondary)
            Button(onClick = onClick) {
                Text(text = action)
            }
        }
    }
}

private fun TransitStopCandidate.searchResultSecondaryText(): String {
    val directionHintText = directionHints.joinToString(" · ") { hint ->
        "${hint.routeNumber} ${hint.destination} 방면"
    }

    return if (directionHintText.isBlank()) {
        city.displayName
    } else {
        "${city.displayName} · $directionHintText"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteStopPickerSheet(
    state: RouteStopPickerState,
    onDismiss: () -> Unit,
    onStopSelected: (TransitStopCandidate) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        RouteStopPickerContent(
            state = state,
            onBack = onDismiss,
            onStopSelected = onStopSelected,
        )
    }
}

@Composable
private fun RouteStopPickerContent(
    state: RouteStopPickerState,
    onBack: () -> Unit,
    onStopSelected: (TransitStopCandidate) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = "선택한 노선", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = state.route.displayName,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(text = state.route.city.displayName)
                Button(onClick = onBack) {
                    Text(text = "닫기")
                }
                Text(text = "정류장 선택", style = MaterialTheme.typography.titleMedium)
            }
        }
        if (state.stops.isEmpty()) {
            item {
                Text(text = "이 노선의 정류장 결과가 없습니다.")
            }
        } else {
            items(state.stops) { stop ->
                CandidateListItem(
                    label = "${stop.displayName} (${stop.stop.displayId})",
                    secondary = "이 노선에 이 정류장 추가",
                    action = "추가",
                    onClick = { onStopSelected(stop) },
                )
            }
        }
        item {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopRoutePickerSheet(
    state: StopRoutePickerState,
    onDismiss: () -> Unit,
    onRouteSelected: (TransitRouteCandidate) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        StopRoutePickerContent(
            state = state,
            onBack = onDismiss,
            onRouteSelected = onRouteSelected,
        )
    }
}

@Composable
private fun StopRoutePickerContent(
    state: StopRoutePickerState,
    onBack: () -> Unit,
    onRouteSelected: (TransitRouteCandidate) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = "선택한 정류장", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "${state.stop.displayName} (${state.stop.stop.displayId})",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(text = state.stop.city.displayName)
                Button(onClick = onBack) {
                    Text(text = "닫기")
                }
                Text(text = "노선 선택", style = MaterialTheme.typography.titleMedium)
            }
        }
        if (state.routes.isEmpty()) {
            item {
                Text(text = "이 정류장의 노선 결과가 없습니다.")
            }
        } else {
            val routeLabels = routeCandidateLabels(state.routes)
            itemsIndexed(state.routes) { index, route ->
                CandidateListItem(
                    label = routeLabels[index],
                    secondary = "이 정류장에 이 노선 추가",
                    action = "추가",
                    onClick = { onRouteSelected(route) },
                )
            }
        }
        item {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private const val SEARCH_DEBOUNCE_MILLIS = 300L

private enum class TransitHomeTab(val label: String) {
    Arrivals("도착 정보"),
    Add("검색/추가"),
}

private class LazyBusArrivalRepository(
    createDelegate: () -> BusArrivalRepository,
) : BusArrivalRepository {
    private val delegate: BusArrivalRepository by lazy(createDelegate)

    override suspend fun getArrivals(query: BusArrivalQuery): BusArrivalBoard =
        delegate.getArrivals(query)
}

private data class RouteStopPickerState(
    val route: TransitRouteCandidate,
    val stops: List<TransitStopCandidate>,
)

private data class StopRoutePickerState(
    val stop: TransitStopCandidate,
    val routes: List<TransitRouteCandidate>,
)
