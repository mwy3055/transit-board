package com.hsk.transitboard

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hsk.transitboard.data.bus.BusArrivalBoard
import com.hsk.transitboard.data.bus.BusArrivalQuery
import com.hsk.transitboard.data.bus.BusArrivalRepository
import com.hsk.transitboard.data.bus.BusRouteArrival
import com.hsk.transitboard.data.bus.CompositeTransitSearchRepository
import com.hsk.transitboard.data.bus.DefaultBusArrivalRepository
import com.hsk.transitboard.data.bus.DefaultSavedTransitPairRepository
import com.hsk.transitboard.data.bus.FakeTransitSearchRepository
import com.hsk.transitboard.data.bus.GbisBusStopDataStore
import com.hsk.transitboard.data.bus.GbisTransitSearchRepository
import com.hsk.transitboard.data.bus.SavedTransitPairRepository
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.SeoulBusStopDataStore
import com.hsk.transitboard.data.bus.SeoulTransitSearchRepository
import com.hsk.transitboard.data.bus.TagoBusStopDataStore
import com.hsk.transitboard.data.bus.TagoTransitSearchRepository
import com.hsk.transitboard.data.bus.TransitBoardDatabase
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitSearchRepository
import com.hsk.transitboard.data.bus.TransitSearchResults
import com.hsk.transitboard.data.bus.TransitStopCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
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
        gbisDataStore = BuildConfig.PUBLIC_DATA_SERVICE_KEY
            .takeIf(String::isNotBlank)
            ?.let(::GbisBusStopDataStore),
        tagoDataStore = BuildConfig.PUBLIC_DATA_SERVICE_KEY
            .takeIf(String::isNotBlank)
            ?.let(::TagoBusStopDataStore),
    )

private fun createTransitSearchRepository(): TransitSearchRepository {
    val seoulRepository = BuildConfig.SEOUL_BUS_SERVICE_KEY
        .takeIf(String::isNotBlank)
        ?.let(::SeoulTransitSearchRepository)
        ?: return FakeTransitSearchRepository()
    val publicDataServiceKey = BuildConfig.PUBLIC_DATA_SERVICE_KEY.takeIf(String::isNotBlank)

    return CompositeTransitSearchRepository(
        primary = seoulRepository,
        gyeonggiRepository = publicDataServiceKey?.let(::GbisTransitSearchRepository),
        incheonRepository = publicDataServiceKey?.let(::TagoTransitSearchRepository),
    )
}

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
    var isSearching by remember { mutableStateOf(false) }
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
        val query = searchText
        if (query.isBlank()) {
            isSearching = false
            searchResults = TransitSearchResults.Empty
            searchErrorMessage = null
            routePicker = null
            stopPicker = null
            return@LaunchedEffect
        }

        isSearching = true
        searchErrorMessage = null
        delay(SEARCH_DEBOUNCE_MILLIS)
        try {
            val results = withContext(Dispatchers.IO) {
                searchRepository.search(query)
            }
            searchResults = results
            searchErrorMessage = null
            isSearching = false
        } catch (exception: CancellationException) {
            throw exception
        } catch (throwable: Throwable) {
            searchResults = TransitSearchResults.Empty
            searchErrorMessage = throwable.toDisplayMessage()
            isSearching = false
        }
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

        val pairsToLoad = selectedPairs
        arrivalState = ArrivalBoardsUiState.Loading(pairsToLoad.toInitialArrivalBoards())

        pairsToLoad
            .map { pair ->
                launch {
                    val board = runCatching {
                        withContext(Dispatchers.IO) {
                            arrivalRepository.getArrivals(
                                BusArrivalQuery(
                                    city = pair.stopCity,
                                    stop = pair.stop,
                                    routes = listOf(pair.route),
                                    maxVehiclesPerRoute = 2,
                                ),
                            )
                        }
                    }.getOrElse { throwable ->
                        BusArrivalBoard(
                            city = pair.stopCity,
                            stop = pair.stop,
                            arrivals = listOf(
                                BusRouteArrival.Failed(
                                    route = pair.route,
                                    throwable = throwable,
                                ),
                            ),
                        )
                    }

                    arrivalState = ArrivalBoardsUiState.Loading(
                        arrivalState.currentBoards().withRouteArrivalBoard(board),
                    )
                }
            }
            .forEach { it.join() }

        arrivalState = ArrivalBoardsUiState.Loaded(arrivalState.currentBoards())
    }

    fun clearSearch() {
        searchText = ""
        searchResults = TransitSearchResults.Empty
        searchErrorMessage = null
        isSearching = false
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

    fun removeSavedPair(pair: SavedTransitRouteStopPair) {
        scope.launch {
            withContext(Dispatchers.IO) {
                savedPairRepository.deletePair(pair.id)
            }
        }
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
                isSearching = isSearching,
                savedPairs = selectedPairs,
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
                onSavedPairRemove = ::removeSavedPair,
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

internal fun List<SavedTransitRouteStopPair>.toInitialArrivalBoards(): List<BusArrivalBoard> =
    groupBy { it.stopCity to it.stop }
        .map { (key, _) ->
            BusArrivalBoard(
                city = key.first,
                stop = key.second,
                arrivals = emptyList(),
            )
        }

internal fun List<BusArrivalBoard>.withRouteArrivalBoard(
    routeBoard: BusArrivalBoard,
): List<BusArrivalBoard> {
    val boardIndex = indexOfFirst { board ->
        board.city == routeBoard.city && board.stop == routeBoard.stop
    }
    if (boardIndex == -1) {
        return this + routeBoard
    }

    return toMutableList().apply {
        this[boardIndex] = this[boardIndex].withRouteArrivals(routeBoard.arrivals)
    }
}

private fun ArrivalBoardsUiState.currentBoards(): List<BusArrivalBoard> =
    when (this) {
        is ArrivalBoardsUiState.Loading -> boards
        is ArrivalBoardsUiState.Loaded -> boards
        else -> emptyList()
    }

private fun BusArrivalBoard.withRouteArrivals(
    routeArrivals: List<BusRouteArrival>,
): BusArrivalBoard =
    copy(
        arrivals = routeArrivals.fold(arrivals) { currentArrivals, routeArrival ->
            currentArrivals.withRouteArrival(routeArrival)
        },
    )

private fun List<BusRouteArrival>.withRouteArrival(
    routeArrival: BusRouteArrival,
): List<BusRouteArrival> {
    val routeIndex = indexOfFirst { it.route == routeArrival.route }
    if (routeIndex == -1) {
        return this + routeArrival
    }

    return toMutableList().apply {
        this[routeIndex] = routeArrival
    }
}

@Composable
private fun AddPairTabContent(
    searchText: String,
    searchResults: TransitSearchResults,
    searchErrorMessage: String?,
    isSearching: Boolean,
    savedPairs: List<SavedTransitRouteStopPair>,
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
    onSavedPairRemove: (SavedTransitRouteStopPair) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AddPairHeader(
            searchText = searchText,
            searchResults = searchResults,
            searchErrorMessage = searchErrorMessage,
            isSearching = isSearching,
        )
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = searchText,
            onValueChange = onSearchTextChange,
            label = { Text("검색어") },
            placeholder = { Text("104, 09168, 삼양") },
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                )
            },
            trailingIcon = {
                if (searchText.isNotEmpty()) {
                    IconButton(
                        modifier = Modifier.semantics {
                            contentDescription = "검색어 지우기"
                        },
                        onClick = onClearSearch,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = null,
                        )
                    }
                }
            },
        )

        searchErrorMessage?.let { message ->
            SearchErrorBanner(message = message)
        }

        SearchResultsContent(
            searchText = searchText,
            results = searchResults,
            isSearching = isSearching,
            onRouteSelected = onRouteSelected,
            onStopSelected = onStopSelected,
        )
    }

    routePicker?.let { picker ->
        RouteStopPickerSheet(
            state = picker,
            savedPairs = savedPairs,
            onDismiss = onClearRoutePicker,
            onStopSelected = { stop ->
                onRouteStopSelected(picker, stop, onClearRoutePicker)
            },
            onSavedPairRemove = onSavedPairRemove,
        )
    }

    stopPicker?.let { picker ->
        StopRoutePickerSheet(
            state = picker,
            savedPairs = savedPairs,
            onDismiss = onClearStopPicker,
            onRouteSelected = { route ->
                onStopRouteSelected(picker, route, onClearStopPicker)
            },
            onSavedPairRemove = onSavedPairRemove,
        )
    }
}

@Composable
private fun AddPairHeader(
    searchText: String,
    searchResults: TransitSearchResults,
    searchErrorMessage: String?,
    isSearching: Boolean,
) {
    val statusText = when {
        searchText.isBlank() -> "노선번호 · 정류장번호 · 정류장명"
        isSearching -> "검색 중..."
        searchErrorMessage != null -> "검색 오류"
        else -> "${searchResults.routes.size}개 노선 · ${searchResults.stops.size}개 정류장"
    }
    val chips = if (searchText.isBlank()) {
        listOf("노선번호", "정류장번호", "정류장명")
    } else if (isSearching) {
        listOf("검색 중")
    } else {
        listOf("${searchResults.routes.size}개 노선", "${searchResults.stops.size}개 정류장")
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "검색/추가",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodyMedium,
                color = if (searchErrorMessage == null) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            chips.forEach { chip ->
                AddPairChip(text = chip)
            }
        }
    }
}

@Composable
private fun AddPairChip(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            text = text,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun SearchErrorBanner(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SearchResultsContent(
    searchText: String,
    results: TransitSearchResults,
    isSearching: Boolean,
    onRouteSelected: (TransitRouteCandidate) -> Unit,
    onStopSelected: (TransitStopCandidate) -> Unit,
) {
    if (isSearching) {
        SearchLoadingIndicator()
        return
    }

    if (results.routes.isEmpty() && results.stops.isEmpty()) {
        SearchStateMessage(
            icon = if (searchText.isBlank()) Icons.Filled.Search else Icons.Filled.DirectionsBus,
            title = if (searchText.isBlank()) "검색어를 입력하세요" else "검색 결과 없음",
            body = if (searchText.isBlank()) "104, 09168, 삼양" else "다른 정류장명이나 노선번호로 다시 검색해 보세요.",
        )
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (results.routes.isNotEmpty()) {
            val routeDisplayTexts = routeSearchResultDisplayTexts(results.routes)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchResultSectionHeader(
                    title = "노선 후보",
                    count = results.routes.size,
                )
                results.routes.forEachIndexed { index, route ->
                    val displayText = routeDisplayTexts[index]
                    CandidateListItem(
                        label = displayText.label,
                        secondary = displayText.secondary,
                        action = "정류장 선택",
                        actionIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        wholeItemSelectable = true,
                        compactLabel = true,
                        labelMaxLines = 2,
                        visual = CandidateVisual.Route(
                            number = routeDisplayNumber(route.route.routeNumber.value),
                            colors = resolveRouteBadgeColors(route.route),
                        ),
                        onClick = { onRouteSelected(route) },
                    )
                }
            }
        }

        if (results.stops.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchResultSectionHeader(
                    title = "정류장 후보",
                    count = results.stops.size,
                )
                results.stops.forEach { stop ->
                    CandidateListItem(
                        label = "${stop.displayName} (${stop.stop.displayId})",
                        secondary = stop.searchResultSecondaryText(),
                        action = "노선 선택",
                        actionIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        wholeItemSelectable = true,
                        visual = CandidateVisual.Stop,
                        onClick = { onStopSelected(stop) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchResultSectionHeader(
    title: String,
    count: Int,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            modifier = Modifier.weight(1f),
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "${count}개",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SearchLoadingIndicator() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 40.dp, bottom = 24.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(32.dp)
                    .semantics {
                        contentDescription = "검색 중"
                    },
            )
            Text(
                text = "검색 중",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "노선과 정류장을 찾고 있어요.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SearchStateMessage(
    icon: ImageVector,
    title: String,
    body: String,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 40.dp, bottom = 24.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = RoundedCornerShape(999.dp),
            ) {
                Icon(
                    modifier = Modifier
                        .padding(12.dp)
                        .size(28.dp),
                    imageVector = icon,
                    contentDescription = null,
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CandidateListItem(
    label: String,
    secondary: String?,
    action: String,
    actionIcon: ImageVector,
    isRemoveAction: Boolean = false,
    wholeItemSelectable: Boolean = false,
    compactLabel: Boolean = false,
    labelMaxLines: Int = 1,
    visual: CandidateVisual,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(8.dp)
    val cardModifier = modifier.fillMaxWidth()

    if (wholeItemSelectable) {
        ElevatedCard(
            onClick = onClick,
            modifier = cardModifier,
            shape = cardShape,
        ) {
            CandidateListItemContent(
                label = label,
                secondary = secondary,
                action = action,
                actionIcon = actionIcon,
                isRemoveAction = isRemoveAction,
                wholeItemSelectable = true,
                compactLabel = compactLabel,
                labelMaxLines = labelMaxLines,
                visual = visual,
                onClick = onClick,
            )
        }
    } else {
        ElevatedCard(
            modifier = cardModifier,
            shape = cardShape,
        ) {
            CandidateListItemContent(
                label = label,
                secondary = secondary,
                action = action,
                actionIcon = actionIcon,
                isRemoveAction = isRemoveAction,
                wholeItemSelectable = false,
                compactLabel = compactLabel,
                labelMaxLines = labelMaxLines,
                visual = visual,
                onClick = onClick,
            )
        }
    }
}

@Composable
private fun CandidateListItemContent(
    label: String,
    secondary: String?,
    action: String,
    actionIcon: ImageVector,
    isRemoveAction: Boolean,
    wholeItemSelectable: Boolean,
    compactLabel: Boolean,
    labelMaxLines: Int,
    visual: CandidateVisual,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CandidateVisualBadge(visual = visual)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = if (compactLabel) {
                    MaterialTheme.typography.bodyMedium
                } else {
                    MaterialTheme.typography.titleMedium
                },
                fontWeight = if (compactLabel) FontWeight.Medium else FontWeight.SemiBold,
                maxLines = labelMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
            secondary?.takeIf(String::isNotBlank)?.let { secondaryText ->
                Text(
                    text = secondaryText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (wholeItemSelectable) {
            Icon(
                modifier = Modifier.size(24.dp),
                imageVector = actionIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Button(
                onClick = onClick,
                colors = if (isRemoveAction) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        modifier = Modifier.size(16.dp),
                        imageVector = actionIcon,
                        contentDescription = null,
                    )
                    Text(text = action)
                }
            }
        }
    }
}

@Composable
private fun CandidateVisualBadge(visual: CandidateVisual) {
    val colors = when (visual) {
        is CandidateVisual.Route -> visual.colors
        CandidateVisual.Stop -> RouteBadgeColors(
            container = MaterialTheme.colorScheme.tertiaryContainer,
            content = MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }

    Surface(
        color = colors.container,
        contentColor = colors.content,
        shape = RoundedCornerShape(6.dp),
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = 54.dp)
                .padding(horizontal = 7.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (visual) {
                is CandidateVisual.Route -> Text(
                    text = visual.number,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                CandidateVisual.Stop -> Icon(
                    modifier = Modifier.size(20.dp),
                    imageVector = Icons.Filled.Place,
                    contentDescription = null,
                )
            }
        }
    }
}

private sealed class CandidateVisual {
    data class Route(
        val number: String,
        val colors: RouteBadgeColors,
    ) : CandidateVisual()

    object Stop : CandidateVisual()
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
    savedPairs: List<SavedTransitRouteStopPair>,
    onDismiss: () -> Unit,
    onStopSelected: (TransitStopCandidate) -> Unit,
    onSavedPairRemove: (SavedTransitRouteStopPair) -> Unit,
) {
    ModalBottomSheet(
        modifier = Modifier.navigationBarsPadding(),
        onDismissRequest = onDismiss,
    ) {
        RouteStopPickerContent(
            state = state,
            savedPairs = savedPairs,
            onBack = onDismiss,
            onStopSelected = onStopSelected,
            onSavedPairRemove = onSavedPairRemove,
        )
    }
}

@Composable
private fun RouteStopPickerContent(
    state: RouteStopPickerState,
    savedPairs: List<SavedTransitRouteStopPair>,
    onBack: () -> Unit,
    onStopSelected: (TransitStopCandidate) -> Unit,
    onSavedPairRemove: (SavedTransitRouteStopPair) -> Unit,
) {
    val headerText = routePickerHeaderText(state.route)
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            RouteSheetPickerHeader(
                route = state.route,
                headerText = headerText,
                onBack = onBack,
            )
        }
        item {
            SearchResultSectionHeader(
                title = "정류장 선택",
                count = state.stops.size,
            )
        }
        if (state.stops.isEmpty()) {
            item {
                SearchStateMessage(
                    icon = Icons.Filled.Place,
                    title = "정류장 결과 없음",
                    body = "다른 노선으로 다시 검색해 보세요.",
                )
            }
        } else {
            items(state.stops) { stop ->
                val candidatePair = TransitRouteStopPair(
                    stopCity = stop.city,
                    stop = stop.stop,
                    routeCity = state.route.city,
                    route = state.route.route,
                )
                val savedPair = findSavedTransitPair(
                    savedPairs = savedPairs,
                    candidate = candidatePair,
                )
                val isSaved = savedPair != null
                CandidateListItem(
                    label = "${stop.displayName} (${stop.stop.displayId})",
                    secondary = null,
                    action = if (isSaved) "제거" else "추가",
                    actionIcon = if (isSaved) Icons.Filled.Delete else Icons.Filled.Add,
                    isRemoveAction = isSaved,
                    visual = CandidateVisual.Stop,
                    onClick = {
                        if (savedPair == null) {
                            onStopSelected(stop)
                        } else {
                            onSavedPairRemove(savedPair)
                        }
                    },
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
    savedPairs: List<SavedTransitRouteStopPair>,
    onDismiss: () -> Unit,
    onRouteSelected: (TransitRouteCandidate) -> Unit,
    onSavedPairRemove: (SavedTransitRouteStopPair) -> Unit,
) {
    ModalBottomSheet(
        modifier = Modifier.navigationBarsPadding(),
        onDismissRequest = onDismiss,
    ) {
        StopRoutePickerContent(
            state = state,
            savedPairs = savedPairs,
            onBack = onDismiss,
            onRouteSelected = onRouteSelected,
            onSavedPairRemove = onSavedPairRemove,
        )
    }
}

@Composable
private fun StopRoutePickerContent(
    state: StopRoutePickerState,
    savedPairs: List<SavedTransitRouteStopPair>,
    onBack: () -> Unit,
    onRouteSelected: (TransitRouteCandidate) -> Unit,
    onSavedPairRemove: (SavedTransitRouteStopPair) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SheetPickerHeader(
                title = "선택한 정류장",
                primary = "${state.stop.displayName} (${state.stop.stop.displayId})",
                secondary = state.stop.city.displayName,
                onBack = onBack,
            )
        }
        item {
            SearchResultSectionHeader(
                title = "노선 선택",
                count = state.routes.size,
            )
        }
        if (state.routes.isEmpty()) {
            item {
                SearchStateMessage(
                    icon = Icons.Filled.DirectionsBus,
                    title = "노선 결과 없음",
                    body = "다른 정류장으로 다시 검색해 보세요.",
                )
            }
        } else {
            val routeDisplayTexts = routeCandidateDisplayTexts(state.routes)
            itemsIndexed(state.routes) { index, route ->
                val candidatePair = TransitRouteStopPair(
                    stopCity = state.stop.city,
                    stop = state.stop.stop,
                    routeCity = route.city,
                    route = route.route,
                )
                val savedPair = findSavedTransitPair(
                    savedPairs = savedPairs,
                    candidate = candidatePair,
                )
                val isSaved = savedPair != null
                val displayText = routeDisplayTexts[index]
                CandidateListItem(
                    label = displayText.label,
                    secondary = displayText.secondary,
                    action = if (isSaved) "제거" else "추가",
                    actionIcon = if (isSaved) Icons.Filled.Delete else Icons.Filled.Add,
                    isRemoveAction = isSaved,
                    visual = CandidateVisual.Route(
                        number = routeDisplayNumber(route.route.routeNumber.value),
                        colors = resolveRouteBadgeColors(route.route),
                    ),
                    onClick = {
                        if (savedPair == null) {
                            onRouteSelected(route)
                        } else {
                            onSavedPairRemove(savedPair)
                        }
                    },
                )
            }
        }
        item {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun RouteSheetPickerHeader(
    route: TransitRouteCandidate,
    headerText: RoutePickerHeaderText,
    onBack: () -> Unit,
) {
    val colors = resolveRouteBadgeColors(route.route)
    val routeTypeLabel = routeTypeDisplayLabel(route.route)
    val regionAndType = listOfNotNull(
        headerText.region.takeIf(String::isNotBlank),
        routeTypeLabel?.takeIf(String::isNotBlank),
    ).joinToString(" | ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                color = colors.container,
                contentColor = colors.content,
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    text = headerText.routeNumber,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = regionAndType,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            headerText.routeSummary?.takeIf(String::isNotBlank)?.let { routeSummary ->
                Text(
                    text = routeSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "닫기",
            )
        }
    }
}

@Composable
private fun SheetPickerHeader(
    title: String,
    primary: String,
    secondary: String,
    tertiary: String? = null,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = primary,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = secondary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            tertiary?.takeIf(String::isNotBlank)?.let { tertiaryText ->
                Text(
                    text = tertiaryText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "닫기",
            )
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
