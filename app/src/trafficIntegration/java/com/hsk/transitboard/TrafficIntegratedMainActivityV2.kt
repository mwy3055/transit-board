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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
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
import com.hsk.transitboard.data.bus.TransitSearchRepository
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
    val searchSession = remember(activity) { ViewModelProvider(activity)[SearchSession::class.java] }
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
                                onClick = {
                                    if (tab == TransitHomeTab.Add && selectedTabIndex == index) {
                                        searchSession.returnToResults = true
                                    }
                                    selectedTabIndex = index
                                },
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

                TransitHomeTab.Add -> TransitSearchTab(
                    modifier = Modifier.padding(contentPadding),
                    session = searchSession,
                    repository = searchRepository,
                    savedPairs = selectedPairs,
                    savedPairRepository = savedPairRepository,
                    currentLocation = currentLocation,
                    lifecycle = activity.lifecycle,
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
