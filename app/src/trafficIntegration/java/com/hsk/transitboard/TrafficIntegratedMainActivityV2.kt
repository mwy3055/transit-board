@file:JvmName("MainActivityKt")

package com.hsk.transitboard

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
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
import com.hsk.transitboard.data.bus.GeoCoordinate
import com.hsk.transitboard.data.bus.SavedTransitPairRepository
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.SeoulBusStopDataStore
import com.hsk.transitboard.data.bus.SeoulTransitSearchRepository
import com.hsk.transitboard.data.bus.StopRouteArrivalPreview
import com.hsk.transitboard.data.bus.TagoBusStopDataStore
import com.hsk.transitboard.data.bus.TagoTransitSearchRepository
import com.hsk.transitboard.data.bus.TransitBoardDatabase
import com.hsk.transitboard.data.bus.TransitRouteAtStop
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitSearchRepository
import com.hsk.transitboard.data.bus.TransitSearchResults
import com.hsk.transitboard.data.bus.TransitStopCandidate
import com.hsk.transitboard.data.credentials.ApiKeyRepository
import com.hsk.transitboard.data.credentials.ApiKeyStorageException
import com.hsk.transitboard.location.CurrentLocationProvider
import com.hsk.transitboard.location.CurrentLocationResult
import com.hsk.transitboard.location.LocationManagerCurrentLocationProvider
import com.hsk.transitboard.location.LocationPermissionState
import com.hsk.transitboard.location.resolveLocationPermissionState
import com.hsk.transitboard.traffic.live.TrafficCredentials
import com.hsk.transitboard.traffic.ui.TrafficTabContent
import io.github.hsk.updater.compose.UpdateHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        lifecycleScope.launch {
            val credentials = try {
                ApiKeyRepository(applicationContext).load()
            } catch (_: ApiKeyStorageException) {
                Toast.makeText(this@MainActivity, "저장된 API 키를 읽지 못했습니다.", Toast.LENGTH_LONG).show()
                TrafficCredentials()
            }

            setContent {
                val arrivalRepository = remember {
                    LazyBusArrivalRepository { createArrivalRepository(credentials) }
                }
                val searchRepository = remember { createTransitSearchRepository(credentials) }
                val savedPairRepository = remember {
                    createSavedTransitPairRepository(applicationContext)
                }
                val currentLocationProvider = remember {
                    LocationManagerCurrentLocationProvider(applicationContext)
                }

                TransitBoardTheme {
                    if (BuildConfig.BUILD_TYPE == "release") UpdateHandler()
                    TransitBoardHome(
                        activity = this@MainActivity,
                        arrivalRepository = arrivalRepository,
                        searchRepository = searchRepository,
                        savedPairRepository = savedPairRepository,
                        currentLocationProvider = currentLocationProvider,
                        credentials = credentials,
                    )
                }
            }
        }
    }
}

private fun createArrivalRepository(credentials: TrafficCredentials): BusArrivalRepository =
    DefaultBusArrivalRepository(
        seoulDataStore = credentials.seoulBus
            .takeIf(String::isNotBlank)
            ?.let(::SeoulBusStopDataStore),
        gbisDataStore = credentials.publicData
            .takeIf(String::isNotBlank)
            ?.let(::GbisBusStopDataStore),
        tagoDataStore = credentials.publicData
            .takeIf(String::isNotBlank)
            ?.let(::TagoBusStopDataStore),
    )

private fun createTransitSearchRepository(credentials: TrafficCredentials): TransitSearchRepository {
    val seoulRepository = credentials.seoulBus
        .takeIf(String::isNotBlank)
        ?.let(::SeoulTransitSearchRepository)
        ?: return FakeTransitSearchRepository()
    val publicDataServiceKey = credentials.publicData.takeIf(String::isNotBlank)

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
    activity: ComponentActivity,
    arrivalRepository: BusArrivalRepository,
    searchRepository: TransitSearchRepository,
    savedPairRepository: SavedTransitPairRepository,
    currentLocationProvider: CurrentLocationProvider,
    credentials: TrafficCredentials,
) {
    val scope = rememberCoroutineScope()
    val groupStore = remember(activity) { StopGroupSettingsStore(activity.applicationContext) }
    val initialGroups = remember(groupStore) { runCatching { groupStore.load() } }
    var groupSettings by remember(groupStore) { mutableStateOf(initialGroups.getOrDefault(StopGroupSettings())) }
    var isSavingGroups by remember { mutableStateOf(false) }
    var stopOrderEditing by rememberSaveable { mutableStateOf(false) }
    var groupSettingsError by remember {
        mutableStateOf(if (initialGroups.isFailure) "그룹 설정을 읽지 못했습니다. 앱을 다시 열어 주세요." else null)
    }
    val tabStateHolder = rememberSaveableStateHolder()

    fun saveGroupSettings(next: StopGroupSettings, onSaved: () -> Unit) {
        if (isSavingGroups || initialGroups.isFailure) return
        isSavingGroups = true
        groupSettingsError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val saveContext = currentCoroutineContext()
                    synchronized(StopGroupSettingsStore.settingsLock) {
                        saveContext.ensureActive()
                        groupStore.save(next)
                    }
                }
                groupSettings = next
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                groupSettingsError = if (stopOrderEditing) {
                    "정류장 순서를 저장하지 못했습니다. 다시 시도해 주세요."
                } else {
                    "그룹 설정을 저장하지 못했습니다. 다시 시도해 주세요."
                }
            } finally {
                isSavingGroups = false
            }
        }
    }
    val permissionPreferences = remember(activity) {
        activity.getSharedPreferences(
            LOCATION_PERMISSION_PREFERENCES,
            Context.MODE_PRIVATE,
        )
    }
    var locationPermissionRequestCount by remember {
        mutableIntStateOf(
            permissionPreferences.getInt(
                LOCATION_PERMISSION_REQUEST_COUNT_KEY,
                0,
            ),
        )
    }
    var permissionState by remember {
        mutableStateOf(
            resolveLocationPermissionState(
                context = activity,
                activity = activity,
                permissionRequestCount = locationPermissionRequestCount,
            ),
        )
    }
    var currentLocation by remember { mutableStateOf<GeoCoordinate?>(null) }
    var deviceLocationState by remember {
        mutableStateOf<ArrivalLocationUiState>(ArrivalLocationUiState.Idle)
    }
    var locationRefreshCount by remember { mutableIntStateOf(0) }
    var stopLocationRefreshCount by remember { mutableIntStateOf(0) }
    var isLocationRefreshing by remember { mutableStateOf(false) }
    var isBackfillingStopLocations by remember { mutableStateOf(false) }
    var stopCoordinatesIncomplete by remember { mutableStateOf(false) }

    fun recordLocationPermissionRequest() {
        locationPermissionRequestCount += 1
        permissionPreferences.edit()
            .putInt(LOCATION_PERMISSION_REQUEST_COUNT_KEY, locationPermissionRequestCount)
            .apply()
    }

    fun applyPermissionState(nextState: LocationPermissionState) {
        permissionState = nextState
        if (nextState == LocationPermissionState.Precise) {
            locationRefreshCount += 1
        } else {
            currentLocation = null
            isLocationRefreshing = false
            deviceLocationState = ArrivalLocationUiState.Idle
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        applyPermissionState(
            resolveLocationPermissionState(
                context = activity,
                activity = activity,
                permissionRequestCount = locationPermissionRequestCount,
            ),
        )
    }

    val locationSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        applyPermissionState(
            resolveLocationPermissionState(
                context = activity,
                activity = activity,
                permissionRequestCount = locationPermissionRequestCount,
            ),
        )
    }

    fun launchLocationPermissionRequest() {
        recordLocationPermissionRequest()
        locationPermissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
        )
    }

    fun refreshCurrentLocationIfPermitted() {
        val nextPermissionState = resolveLocationPermissionState(
            context = activity,
            activity = activity,
            permissionRequestCount = locationPermissionRequestCount,
        )
        applyPermissionState(nextPermissionState)
    }

    fun requestLocationPermissionOrRefresh() {
        val nextPermissionState = resolveLocationPermissionState(
            context = activity,
            activity = activity,
            permissionRequestCount = locationPermissionRequestCount,
        )
        permissionState = nextPermissionState
        when (nextPermissionState) {
            LocationPermissionState.Precise -> locationRefreshCount += 1
            LocationPermissionState.NotRequested,
            LocationPermissionState.Approximate,
            LocationPermissionState.Denied,
            -> launchLocationPermissionRequest()

            LocationPermissionState.ApproximateBlocked,
            LocationPermissionState.Blocked,
            -> {
                currentLocation = null
                deviceLocationState = ArrivalLocationUiState.PermissionRequired
                locationSettingsLauncher.launch(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", activity.packageName, null),
                    ),
                )
            }
        }
    }
    var searchText by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf(TransitSearchResults.Empty) }
    var searchErrorMessage by remember { mutableStateOf<String?>(null) }
    var isSearching by remember { mutableStateOf(false) }
    var routePicker by remember { mutableStateOf<RouteStopPickerState?>(null) }
    var stopPicker by remember { mutableStateOf<StopRoutePickerState?>(null) }
    var stopPickerRequestCount by remember { mutableIntStateOf(0) }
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
    var autoRefreshDeadlineElapsedRealtime by remember {
        mutableLongStateOf(
            SystemClock.elapsedRealtime() + ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS,
        )
    }
    var autoRefreshRemainingMillis by remember {
        mutableLongStateOf(ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS)
    }

    LaunchedEffect(Unit) {
        when (permissionState) {
            LocationPermissionState.NotRequested -> launchLocationPermissionRequest()
            LocationPermissionState.Precise -> locationRefreshCount += 1
            LocationPermissionState.Approximate,
            LocationPermissionState.ApproximateBlocked,
            LocationPermissionState.Denied,
            LocationPermissionState.Blocked,
            -> Unit
        }
    }

    DisposableEffect(
        activity,
        permissionState,
        locationPermissionRequestCount,
    ) {
        var isLocationModeReceiverRegistered = false
        val locationManager = activity.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        var lastKnownLocationEnabled: Boolean? = null

        fun readLocationEnabled(): Boolean? =
            runCatching { LocationManagerCompat.isLocationEnabled(locationManager) }.getOrNull()

        val locationModeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == LocationManager.MODE_CHANGED_ACTION) {
                    val locationEnabled = readLocationEnabled()
                    if (
                        locationEnabled != null &&
                        locationEnabled == lastKnownLocationEnabled
                    ) {
                        return
                    }
                    lastKnownLocationEnabled = locationEnabled
                    refreshCurrentLocationIfPermitted()
                }
            }
        }

        fun registerLocationModeReceiver() {
            if (isLocationModeReceiverRegistered) {
                return
            }
            lastKnownLocationEnabled = readLocationEnabled()
            ContextCompat.registerReceiver(
                activity,
                locationModeReceiver,
                IntentFilter(LocationManager.MODE_CHANGED_ACTION),
                ContextCompat.RECEIVER_EXPORTED,
            )
            isLocationModeReceiverRegistered = true
        }

        fun unregisterLocationModeReceiver() {
            if (!isLocationModeReceiverRegistered) {
                return
            }
            activity.unregisterReceiver(locationModeReceiver)
            isLocationModeReceiverRegistered = false
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    registerLocationModeReceiver()
                    val nextPermissionState = resolveLocationPermissionState(
                        context = activity,
                        activity = activity,
                        permissionRequestCount = locationPermissionRequestCount,
                    )
                    if (nextPermissionState != permissionState) {
                        applyPermissionState(nextPermissionState)
                    }
                }

                Lifecycle.Event.ON_STOP -> unregisterLocationModeReceiver()
                else -> Unit
            }
        }
        if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            registerLocationModeReceiver()
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            unregisterLocationModeReceiver()
        }
    }

    LaunchedEffect(locationRefreshCount, permissionState) {
        if (locationRefreshCount == 0 || permissionState != LocationPermissionState.Precise) {
            return@LaunchedEffect
        }

        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val previousLocation = currentLocation
            isLocationRefreshing = true
            deviceLocationState = ArrivalLocationUiState.Loading
            try {
                val result = try {
                    currentLocationProvider.currentLocation(
                        onProvisionalLocation = { provisionalLocation ->
                            if (currentLocation != provisionalLocation.coordinate) {
                                currentLocation = provisionalLocation.coordinate
                            }
                        },
                    )
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: SecurityException) {
                    CurrentLocationResult.PermissionDenied
                } catch (_: Throwable) {
                    CurrentLocationResult.Unavailable
                }

                when (result) {
                    is CurrentLocationResult.Success -> {
                        if (currentLocation != result.coordinate) {
                            currentLocation = result.coordinate
                        }
                        deviceLocationState = ArrivalLocationUiState.Current
                    }

                    CurrentLocationResult.LocationDisabled -> {
                        currentLocation = null
                        deviceLocationState = ArrivalLocationUiState.LocationDisabled
                    }

                    CurrentLocationResult.PermissionDenied -> {
                        currentLocation = null
                        permissionState = resolveLocationPermissionState(
                            context = activity,
                            activity = activity,
                            permissionRequestCount = locationPermissionRequestCount,
                        )
                        deviceLocationState = ArrivalLocationUiState.PermissionRequired
                    }

                    CurrentLocationResult.Unavailable -> {
                        currentLocation = previousLocation
                        deviceLocationState = if (previousLocation == null) {
                            ArrivalLocationUiState.Failed()
                        } else {
                            ArrivalLocationUiState.LastKnown
                        }
                    }
                }
            } finally {
                isLocationRefreshing = false
            }
        }
    }

    LaunchedEffect(selectedPairIds, stopLocationRefreshCount) {
        if (selectedPairs.isEmpty()) {
            isBackfillingStopLocations = false
            stopCoordinatesIncomplete = false
            return@LaunchedEffect
        }
        if (selectedPairs.none { pair -> pair.stopLocation == null }) {
            isBackfillingStopLocations = false
            stopCoordinatesIncomplete = false
            return@LaunchedEffect
        }

        val pairsToResolve = selectedPairs
        isBackfillingStopLocations = true
        try {
            val result = try {
                withContext(Dispatchers.IO) {
                    backfillMissingStopLocations(
                        pairs = pairsToResolve,
                        searchRepository = searchRepository,
                        savedPairRepository = savedPairRepository,
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Throwable) {
                null
            }
            stopCoordinatesIncomplete = result == null || result.unresolvedStopCount > 0
        } finally {
            isBackfillingStopLocations = false
        }
    }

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
        val initialBoards = pairsToLoad.toInitialArrivalBoards(arrivalState.currentBoards())
        val loadingState = ArrivalBoardsUiState.Loading(
            boards = initialBoards,
            hasPreviousArrivals = initialBoards.any { it.arrivals.isNotEmpty() },
        )
        arrivalState = loadingState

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
                        if (throwable is CancellationException) throw throwable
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

                    arrivalState = loadingState.copy(
                        boards = arrivalState.currentBoards().withRouteArrivalBoard(board),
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
        stopPickerRequestCount += 1
        val requestId = stopPickerRequestCount
        searchErrorMessage = null
        stopPicker = loadingStopRoutePickerState(
            requestId = requestId,
            stop = stop,
        )
        routePicker = null

        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    searchRepository.getRouteOptionsForStop(stop)
                }
            }.fold(
                onSuccess = { routeOptions ->
                    stopPicker = stopPicker.withLoadedRouteOptions(
                        requestId = requestId,
                        routeOptions = routeOptions,
                    )
                },
                onFailure = { throwable ->
                    stopPicker = stopPicker.withRouteLoadFailure(
                        requestId = requestId,
                        message = throwable.toDisplayMessage(),
                    )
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
                stopLocation = stop.stopLocation,
            ),
            onSaved = onSaved,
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
                stopLocation = picker.stop.stopLocation,
            ),
        )
    }

    fun removeSavedPair(pair: SavedTransitRouteStopPair) {
        scope.launch {
            withContext(Dispatchers.IO) {
                savedPairRepository.deletePair(pair.id)
            }
        }
    }

    val locationUiState = when {
        permissionState == LocationPermissionState.Approximate ->
            ArrivalLocationUiState.PrecisePermissionRequired

        permissionState == LocationPermissionState.ApproximateBlocked ->
            ArrivalLocationUiState.PrecisePermissionRequired

        permissionState != LocationPermissionState.Precise ->
            ArrivalLocationUiState.PermissionRequired

        isLocationRefreshing || isBackfillingStopLocations ->
            ArrivalLocationUiState.Loading

        stopCoordinatesIncomplete ->
            ArrivalLocationUiState.StopCoordinatesIncomplete

        else -> deviceLocationState
    }
    val isUnifiedRefreshing =
        arrivalState is ArrivalBoardsUiState.Loading ||
            isLocationRefreshing ||
            isBackfillingStopLocations

    fun resetArrivalAutoRefreshTimer() {
        autoRefreshRemainingMillis = ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS
        autoRefreshDeadlineElapsedRealtime =
            SystemClock.elapsedRealtime() + ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS
    }

    fun refreshAll() {
        if (selectedPairs.isEmpty() || isUnifiedRefreshing) {
            return
        }
        resetArrivalAutoRefreshTimer()
        refreshCount += 1
        stopLocationRefreshCount += 1
        refreshCurrentLocationIfPermitted()
    }

    val latestHasSavedPairs by rememberUpdatedState(selectedPairs.isNotEmpty())
    val latestIsUnifiedRefreshing by rememberUpdatedState(isUnifiedRefreshing)
    val latestRefreshAll by rememberUpdatedState(newValue = { refreshAll() })

    LaunchedEffect(activity) {
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            resetArrivalAutoRefreshTimer()
            val refreshRequestedOnResume =
                latestHasSavedPairs && !latestIsUnifiedRefreshing
            if (refreshRequestedOnResume) {
                latestRefreshAll()
            }
            var timerPaused =
                refreshRequestedOnResume ||
                    !latestHasSavedPairs ||
                    latestIsUnifiedRefreshing

            while (true) {
                val hasSavedPairs = latestHasSavedPairs
                val isRefreshing = latestIsUnifiedRefreshing
                when {
                    !hasSavedPairs || isRefreshing -> {
                        if (!timerPaused) {
                            resetArrivalAutoRefreshTimer()
                        }
                        timerPaused = true
                    }

                    else -> {
                        if (timerPaused) {
                            resetArrivalAutoRefreshTimer()
                            timerPaused = false
                        }
                        val remainingMillis = (
                            autoRefreshDeadlineElapsedRealtime -
                                SystemClock.elapsedRealtime()
                            ).coerceAtLeast(0L)
                        autoRefreshRemainingMillis = remainingMillis
                        if (
                            shouldRequestArrivalAutoRefresh(
                                hasSavedPairs = hasSavedPairs,
                                isRefreshing = isRefreshing,
                                remainingMillis = remainingMillis,
                            )
                        ) {
                            latestRefreshAll()
                            timerPaused = true
                        }
                    }
                }
                delay(ARRIVAL_AUTO_REFRESH_TIMER_TICK_MILLIS)
            }
        }
    }

    fun openAppLocationSettings() {
        locationSettingsLauncher.launch(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", activity.packageName, null),
            ),
        )
    }

    fun handleLocationAction() {
        when (locationUiState) {
            ArrivalLocationUiState.PermissionRequired -> {
                if (permissionState == LocationPermissionState.Blocked) {
                    openAppLocationSettings()
                } else {
                    requestLocationPermissionOrRefresh()
                }
            }

            ArrivalLocationUiState.PrecisePermissionRequired -> {
                if (permissionState == LocationPermissionState.ApproximateBlocked) {
                    openAppLocationSettings()
                } else {
                    requestLocationPermissionOrRefresh()
                }
            }

            ArrivalLocationUiState.LocationDisabled ->
                locationSettingsLauncher.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))

            ArrivalLocationUiState.StopCoordinatesIncomplete -> {
                stopLocationRefreshCount += 1
                refreshCurrentLocationIfPermitted()
            }

            is ArrivalLocationUiState.Failed -> refreshCurrentLocationIfPermitted()
            ArrivalLocationUiState.Idle,
            ArrivalLocationUiState.Loading,
            ArrivalLocationUiState.Current,
            ArrivalLocationUiState.LastKnown,
            -> Unit
        }
    }

    var selectedTabIndex by rememberSaveable {
        mutableIntStateOf(TransitHomeTab.Arrivals.ordinal)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            if (!stopOrderEditing) {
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
            }
        },
    ) { contentPadding ->
        tabStateHolder.SaveableStateProvider(selectedTabIndex) {
            when (TransitHomeTab.entries[selectedTabIndex]) {
                TransitHomeTab.Arrivals -> GroupedArrivalTabContent(
                    modifier = Modifier.padding(contentPadding),
                    pairs = selectedPairs,
                    settings = groupSettings,
                    onSaveSettings = ::saveGroupSettings,
                    isSaving = isSavingGroups,
                    settingsAvailable = initialGroups.isSuccess,
                    settingsError = groupSettingsError,
                    stopOrderEditing = stopOrderEditing,
                    onStopOrderEditingChange = {
                        stopOrderEditing = it
                        if (it && initialGroups.isSuccess) groupSettingsError = null
                    },
                    arrivalState = arrivalState,
                    currentLocation = currentLocation,
                    locationState = locationUiState,
                    isRefreshing = isUnifiedRefreshing,
                    autoRefreshRemainingMillis = autoRefreshRemainingMillis,
                    onRefresh = ::refreshAll,
                    onLocationAction = ::handleLocationAction,
                    onReorderRoutes = { reorderedPairs ->
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                savedPairRepository.reorderPairs(reorderedPairs)
                            }
                        }
                    },
                )

                TransitHomeTab.Traffic -> TrafficTabContent(
                    modifier = Modifier.padding(contentPadding),
                    credentials = credentials,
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
        } // SaveableStateProvider keeps each top-level tab's state across navigation.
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

internal fun List<SavedTransitRouteStopPair>.toInitialArrivalBoards(
    previousBoards: List<BusArrivalBoard> = emptyList(),
): List<BusArrivalBoard> {
    val previousBoardsByStop = previousBoards.associateBy {
        savedStopIdentity(city = it.city, stop = it.stop)
    }
    return groupBy { it.stopCity to it.stop }
        .map { (key, pairs) ->
            val routes = pairs.map { it.route }.toSet()
            val previousBoard = previousBoardsByStop[savedStopIdentity(key.first, key.second)]
            BusArrivalBoard(
                city = key.first,
                stop = key.second,
                arrivals = previousBoard?.arrivals.orEmpty().filter { it.route in routes },
            )
        }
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
    onStopRouteSelected: (StopRoutePickerState, TransitRouteCandidate) -> Unit,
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
            onRetry = { onStopSelected(picker.stop) },
            onRouteSelected = { route ->
                onStopRouteSelected(picker, route)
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
private fun SearchLoadingIndicator(
    title: String = "검색 중",
    body: String = "노선과 정류장을 찾고 있어요.",
) {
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
                        contentDescription = title
                    },
            )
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
    onRetry: () -> Unit,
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
            onRetry = onRetry,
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
    onRetry: () -> Unit,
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
        if (state.isLoading) {
            item {
                SearchLoadingIndicator(
                    title = "노선을 불러오는 중",
                    body = "이 정류장을 지나는 노선을 확인하고 있어요.",
                )
            }
        } else if (state.loadErrorMessage != null) {
            item {
                SearchErrorBanner(message = state.loadErrorMessage)
            }
            item {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onRetry,
                ) {
                    Text(text = "다시 시도")
                }
            }
        } else {
            item {
                SearchResultSectionHeader(
                    title = "노선 선택",
                    count = state.routeOptions.size,
                )
            }
            if (state.routeOptions.isEmpty()) {
                item {
                    SearchStateMessage(
                        icon = Icons.Filled.DirectionsBus,
                        title = "노선 결과 없음",
                        body = "다른 정류장으로 다시 검색해 보세요.",
                    )
                }
            } else {
                val routeDisplayTexts = routeCandidateDisplayTexts(
                    state.routeOptions.map(TransitRouteAtStop::route),
                )
                itemsIndexed(state.routeOptions) { index, routeOption ->
                    val route = routeOption.route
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
                    val displayText = routeDisplayTexts[index].withStopRouteArrivalPreview(
                        routeOption.arrivalPreview,
                    )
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
private const val LOCATION_PERMISSION_PREFERENCES = "location-permission"
private const val LOCATION_PERMISSION_REQUEST_COUNT_KEY = "request-count"

private enum class TransitHomeTab(val label: String) {
    Arrivals("도착 정보"),
    Add("검색/추가"),
    Traffic("교통"),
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

internal data class StopRoutePickerState(
    val requestId: Int,
    val stop: TransitStopCandidate,
    val routeOptions: List<TransitRouteAtStop>,
    val isLoading: Boolean,
    val loadErrorMessage: String?,
)

internal fun loadingStopRoutePickerState(
    requestId: Int,
    stop: TransitStopCandidate,
): StopRoutePickerState =
    StopRoutePickerState(
        requestId = requestId,
        stop = stop,
        routeOptions = emptyList(),
        isLoading = true,
        loadErrorMessage = null,
    )

internal fun StopRoutePickerState?.withLoadedRouteOptions(
    requestId: Int,
    routeOptions: List<TransitRouteAtStop>,
): StopRoutePickerState? =
    if (this?.requestId == requestId) {
        copy(
            routeOptions = routeOptions,
            isLoading = false,
            loadErrorMessage = null,
        )
    } else {
        this
    }

internal fun StopRoutePickerState?.withRouteLoadFailure(
    requestId: Int,
    message: String,
): StopRoutePickerState? =
    if (this?.requestId == requestId) {
        copy(
            routeOptions = emptyList(),
            isLoading = false,
            loadErrorMessage = message,
        )
    } else {
        this
    }

internal fun StopRouteArrivalPreview?.toStopRoutePickerArrivalText(): String {
    return this?.primaryMessage?.trim()?.takeIf(String::isNotBlank)
        ?: this?.secondaryMessage?.trim()?.takeIf(String::isNotBlank)
        ?: "도착 정보 없음"
}

internal fun RouteCandidateDisplayText.withStopRouteArrivalPreview(
    arrivalPreview: StopRouteArrivalPreview?,
): RouteCandidateDisplayText =
    copy(secondary = arrivalPreview.toStopRoutePickerArrivalText())
