package com.hsk.transitboard

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hsk.transitboard.data.bus.ApproachingBus
import com.hsk.transitboard.data.bus.BusArrivalBoard
import com.hsk.transitboard.data.bus.BusArrivalQuery
import com.hsk.transitboard.data.bus.BusArrivalRepository
import com.hsk.transitboard.data.bus.BusArrivalRepositoryException
import com.hsk.transitboard.data.bus.BusApproachPositions
import com.hsk.transitboard.data.bus.BusDataProvider
import com.hsk.transitboard.data.bus.BusRouteArrival
import com.hsk.transitboard.data.bus.BusStopDataException
import com.hsk.transitboard.data.bus.DefaultBusArrivalRepository
import com.hsk.transitboard.data.bus.DefaultSavedTransitPairRepository
import com.hsk.transitboard.data.bus.FakeTransitSearchRepository
import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderRouteIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.SavedTransitPairRepository
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.SeoulBusStopDataStore
import com.hsk.transitboard.data.bus.SeoulTransitSearchRepository
import com.hsk.transitboard.data.bus.TagoBusStopDataStore
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitBoardDatabase
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitSearchRepository
import com.hsk.transitboard.data.bus.TransitSearchResults
import com.hsk.transitboard.data.bus.TransitStopCandidate
import com.hsk.transitboard.data.bus.TransitStopRef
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
private fun TransitBoardTheme(content: @Composable () -> Unit) {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.White,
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
    var refreshCount by remember { mutableIntStateOf(0) }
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

    LaunchedEffect(selectedPairs, refreshCount) {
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

    fun addPair(pair: TransitRouteStopPair) {
        scope.launch {
            withContext(Dispatchers.IO) {
                savedPairRepository.upsertPair(pair)
            }
            searchErrorMessage = null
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
    ) {
        addPair(
            TransitRouteStopPair(
                stopCity = stop.city,
                stop = stop.stop,
                routeCity = picker.route.city,
                route = picker.route.route,
            ),
        )
    }

    fun addStopRoutePair(
        picker: StopRoutePickerState,
        route: TransitRouteCandidate,
    ) {
        addPair(
            TransitRouteStopPair(
                stopCity = picker.stop.city,
                stop = picker.stop.stop,
                routeCity = route.city,
                route = route.route,
            ),
        )
    }

    var selectedTabIndex by rememberSaveable {
        mutableIntStateOf(TransitHomeTab.Arrivals.ordinal)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            PrimaryTabRow(selectedTabIndex = selectedTabIndex) {
                TransitHomeTab.entries.forEachIndexed { index, tab ->
                    Tab(
                        selected = selectedTabIndex == index,
                        onClick = { selectedTabIndex = index },
                        text = { Text(text = tab.label) },
                    )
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
                onRouteStopSelected = ::addRouteStopPair,
                onStopRouteSelected = ::addStopRoutePair,
            )
        }
    }
}

@Composable
private fun ArrivalTabContent(
    pairs: List<SavedTransitRouteStopPair>,
    arrivalState: ArrivalBoardsUiState,
    onRefresh: () -> Unit,
    onRemove: (SavedTransitRouteStopPair) -> Unit,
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
            text = "도착 정보",
            style = MaterialTheme.typography.titleLarge,
        )

        SelectedPairsContent(
            pairs = pairs,
            onRemove = onRemove,
        )

        if (pairs.isNotEmpty()) {
            Button(onClick = onRefresh) {
                Text(text = "새로고침")
            }
        }

        ArrivalBoardsContent(state = arrivalState)
    }
}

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
    onRouteStopSelected: (RouteStopPickerState, TransitStopCandidate) -> Unit,
    onStopRouteSelected: (StopRoutePickerState, TransitRouteCandidate) -> Unit,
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

        routePicker?.let { picker ->
            RouteStopPickerContent(
                state = picker,
                onStopSelected = { stop ->
                    onRouteStopSelected(picker, stop)
                },
            )
        }

        stopPicker?.let { picker ->
            StopRoutePickerContent(
                state = picker,
                onRouteSelected = { route ->
                    onStopRouteSelected(picker, route)
                },
            )
        }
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
            Text(text = "노선 후보", style = MaterialTheme.typography.titleMedium)
            results.routes.forEach { route ->
                CandidateButton(
                    label = route.displayName,
                    secondary = route.city.displayName,
                    action = "정류장 선택",
                    onClick = { onRouteSelected(route) },
                )
            }
        }

        if (results.stops.isNotEmpty()) {
            Text(text = "정류장 후보", style = MaterialTheme.typography.titleMedium)
            results.stops.forEach { stop ->
                CandidateButton(
                    label = "${stop.displayName} (${stop.stop.displayId})",
                    secondary = stop.city.displayName,
                    action = "노선 선택",
                    onClick = { onStopSelected(stop) },
                )
            }
        }
    }
}

@Composable
private fun CandidateButton(
    label: String,
    secondary: String,
    action: String,
    onClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label)
        Text(text = secondary)
        Button(onClick = onClick) {
            Text(text = action)
        }
    }
}

@Composable
private fun RouteStopPickerContent(
    state: RouteStopPickerState,
    onStopSelected: (TransitStopCandidate) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "${state.route.displayName} 정류장",
            style = MaterialTheme.typography.titleMedium,
        )
        state.stops.forEach { stop ->
            CandidateButton(
                label = "${stop.displayName} (${stop.stop.displayId})",
                secondary = "이 노선에 이 정류장 추가",
                action = "추가",
                onClick = { onStopSelected(stop) },
            )
        }
    }
}

@Composable
private fun StopRoutePickerContent(
    state: StopRoutePickerState,
    onRouteSelected: (TransitRouteCandidate) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "${state.stop.displayName} 경유 노선",
            style = MaterialTheme.typography.titleMedium,
        )
        state.routes.forEach { route ->
            CandidateButton(
                label = route.displayName,
                secondary = "이 정류장에 이 노선 추가",
                action = "추가",
                onClick = { onRouteSelected(route) },
            )
        }
    }
}

@Composable
private fun SelectedPairsContent(
    pairs: List<SavedTransitRouteStopPair>,
    onRemove: (SavedTransitRouteStopPair) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = "추가한 항목", style = MaterialTheme.typography.titleMedium)
        if (pairs.isEmpty()) {
            Text(text = "아직 추가한 정류장과 노선이 없습니다.")
            return@Column
        }

        pairs.forEach { pair ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = "${pair.route.routeNumber.value}번 (${pair.routeCity.displayName})")
                Text(
                    text = "${pair.stop.displayName ?: pair.stop.displayId} " +
                        "(${pair.stop.displayId}, ${pair.stopCity.displayName})",
                )
                Button(onClick = { onRemove(pair) }) {
                    Text(text = "삭제")
                }
            }
        }
    }
}

@Composable
private fun ArrivalBoardsContent(state: ArrivalBoardsUiState) {
    when (state) {
        ArrivalBoardsUiState.Idle -> Unit
        ArrivalBoardsUiState.Loading -> Text(text = "도착정보를 불러오는 중...")
        is ArrivalBoardsUiState.Loaded -> state.boards.forEach { ArrivalBoardContent(it) }
        is ArrivalBoardsUiState.Failed -> ErrorContent(state.throwable)
    }
}

@Composable
private fun ArrivalBoardContent(board: BusArrivalBoard) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        board.arrivals.forEach { arrival ->
            HorizontalDivider()
            when (arrival) {
                is BusRouteArrival.Loaded -> RouteArrivalContent(arrival.positions)
                is BusRouteArrival.Failed -> RouteErrorContent(arrival)
            }
        }
    }
}

@Composable
private fun RouteArrivalContent(positions: BusApproachPositions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "${positions.routeNumber.value}번 도착정보",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(text = "노선 ID: ${positions.providerRouteId}")
        Text(text = "정류장 순번: ${positions.targetStopOrder}")
        Text(text = "조회 시각(ms): ${positions.fetchedAtMillis}")

        if (positions.vehicles.isEmpty()) {
            Text(text = "도착 정보가 없습니다.")
            return@Column
        }

        positions.vehicles.forEachIndexed { index, bus ->
            BusContent(index = index, bus = bus)
        }
    }
}

@Composable
private fun RouteErrorContent(arrival: BusRouteArrival.Failed) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "${arrival.route.routeNumber.value}번 도착정보",
            style = MaterialTheme.typography.titleMedium,
        )
        ErrorContent(arrival.throwable)
    }
}

@Composable
private fun BusContent(
    index: Int,
    bus: ApproachingBus,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = "${index + 1}번째 버스")
        Text(text = bus.primaryMessage())
        Text(text = "차량 ID: ${bus.vehicleId ?: "-"}")
        Text(text = "현재 위치: ${bus.currentStopName ?: "-"}")
        Text(text = "남은 정류장: ${bus.stopsAway}")
        Text(text = "예상 시간: ${bus.estimatedArrivalSeconds?.formatSeconds() ?: "-"}")
    }
}

@Composable
private fun ErrorContent(throwable: Throwable) {
    Text(
        modifier = Modifier.fillMaxWidth(),
        text = "오류: ${throwable.toDisplayMessage()}",
    )
}

private fun Throwable.toDisplayMessage(): String =
    when (this) {
        is BusArrivalRepositoryException -> when (val currentReason = reason) {
            is BusArrivalRepositoryException.Reason.MissingDataStore ->
                "${currentReason.provider} API 키가 설정되지 않았습니다."

            is BusArrivalRepositoryException.Reason.UnsupportedStop ->
                "지원할 수 있는 provider ID가 없는 정류장입니다. (${currentReason.stop.displayId})"
        }

        is BusStopDataException -> when (val currentReason = reason) {
            is BusStopDataException.Reason.ApiRejected ->
                if (
                    currentReason.provider == BusDataProvider.SEOUL &&
                    currentReason.code == SEOUL_AUTH_FAILURE_CODE
                ) {
                    "서울 버스 API 인증 실패: local.properties에 SEOUL_BUS_SERVICE_KEY를 설정하세요. (${currentReason.providerMessage})"
                } else {
                    "${currentReason.provider} API 오류 ${currentReason.code}: ${currentReason.providerMessage}"
                }

            else -> message ?: currentReason.toString()
        }

        else -> message ?: javaClass.simpleName
    }

private fun ApproachingBus.primaryMessage(): String =
    arrivalMessage ?: "도착 메시지 없음"

private const val SEOUL_AUTH_FAILURE_CODE = "7"
private const val SEARCH_DEBOUNCE_MILLIS = 300L

private enum class TransitHomeTab(val label: String) {
    Arrivals("도착 정보"),
    Add("검색/추가"),
}

private fun Int.formatSeconds(): String {
    val minutes = this / 60
    val seconds = this % 60
    return if (minutes > 0) {
        "${minutes}분 ${seconds}초"
    } else {
        "${seconds}초"
    }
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

private sealed interface ArrivalBoardsUiState {
    data object Idle : ArrivalBoardsUiState
    data object Loading : ArrivalBoardsUiState
    data class Loaded(val boards: List<BusArrivalBoard>) : ArrivalBoardsUiState
    data class Failed(val throwable: Throwable) : ArrivalBoardsUiState
}

@Preview(showBackground = true)
@Composable
private fun TransitBoardHomePreview() {
    TransitBoardTheme {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "정류장과 노선 추가")
            Text(text = "예: 104, 09168, 삼양")
            SelectedPairsContent(
                pairs = listOf(PreviewSavedPair),
                onRemove = {},
            )
            ArrivalBoardContent(PreviewArrivalBoard)
        }
    }
}

private val PreviewCity = TransitCity(
    displayName = "서울특별시",
    normalizedName = "seoul",
    providerIds = ProviderCityIds(isSeoul = true),
)

private val PreviewStop = TransitStopRef(
    displayId = "09168",
    displayName = "삼양동사거리.래미안트리베라",
    providerIds = ProviderStopIds(seoulArsId = "09168"),
)

private val PreviewRoute = TransitRouteRef(
    routeNumber = RouteNumber("104"),
    providerIds = ProviderRouteIds(seoulBusRouteId = "100100009"),
)

private val PreviewPair = TransitRouteStopPair(
    stopCity = PreviewCity,
    stop = PreviewStop,
    routeCity = PreviewCity,
    route = PreviewRoute,
)

private val PreviewSavedPair = SavedTransitRouteStopPair(
    id = 1L,
    stopCity = PreviewPair.stopCity,
    stop = PreviewPair.stop,
    routeCity = PreviewPair.routeCity,
    route = PreviewPair.route,
    sortOrder = 0,
    createdAtMillis = 0L,
    updatedAtMillis = 0L,
)

private val PreviewArrivalBoard = BusArrivalBoard(
    city = PreviewCity,
    stop = PreviewStop,
    arrivals = listOf(
        BusRouteArrival.Loaded(
            route = PreviewRoute,
            positions = BusApproachPositions(
                provider = BusDataProvider.SEOUL,
                city = PreviewCity,
                routeNumber = PreviewRoute.routeNumber,
                stop = PreviewStop,
                providerRouteId = "100100009",
                targetStopOrder = 14,
                vehicles = listOf(
                    ApproachingBus(
                        vehicleId = "108032574",
                        plateNumber = null,
                        currentStopId = "09167",
                        currentStopName = "삼양동사거리.래미안트리베라",
                        currentStopOrder = 13,
                        stopsAway = 1,
                        latitude = null,
                        longitude = null,
                        routeType = "3",
                        arrivalMessage = "2분 1초후[1번째 전]",
                        estimatedArrivalSeconds = 125,
                    ),
                ),
                fetchedAtMillis = 0L,
            ),
        ),
    ),
)
