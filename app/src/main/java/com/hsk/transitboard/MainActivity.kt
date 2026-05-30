package com.hsk.transitboard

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
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderRouteIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.SeoulBusStopDataStore
import com.hsk.transitboard.data.bus.TagoBusStopDataStore
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitStopRef

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val repository = DefaultBusArrivalRepository(
            seoulDataStore = BuildConfig.SEOUL_BUS_SERVICE_KEY
                .takeIf(String::isNotBlank)
                ?.let(::SeoulBusStopDataStore),
            tagoDataStore = BuildConfig.PUBLIC_DATA_SERVICE_KEY
                .takeIf(String::isNotBlank)
                ?.let(::TagoBusStopDataStore),
        )

        setContent {
            TransitBoardTheme {
                TransitBoardHome(repository = repository)
            }
        }
    }
}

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
private fun TransitBoardHome(repository: BusArrivalRepository) {
    var refreshCount by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<BusArrivalUiState>(BusArrivalUiState.Loading) }

    LaunchedEffect(refreshCount) {
        state = BusArrivalUiState.Loading
        state = runCatching {
            repository.getArrivals(SeoulStop09168ArrivalsQuery)
        }.fold(
            onSuccess = BusArrivalUiState::Loaded,
            onFailure = { BusArrivalUiState.Failed(it) },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "서울 정류장 ${SeoulStop09168ArrivalsQuery.stop.displayId}",
            style = MaterialTheme.typography.titleLarge,
        )
        Text(text = "노선 ${SeoulStop09168ArrivalsQuery.routes.joinToString { it.routeNumber.value }}")
        Button(
            onClick = { refreshCount += 1 },
        ) {
            Text(text = "새로고침")
        }

        when (val currentState = state) {
            BusArrivalUiState.Loading -> Text(text = "불러오는 중...")
            is BusArrivalUiState.Loaded -> ArrivalBoardContent(currentState.board)
            is BusArrivalUiState.Failed -> ErrorContent(currentState.throwable)
        }
    }
}

@Composable
private fun ArrivalBoardContent(board: BusArrivalBoard) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        board.arrivals.forEach { arrival ->
            when (arrival) {
                is BusRouteArrival.Loaded -> RouteArrivalContent(arrival.positions)
                is BusRouteArrival.Failed -> RouteErrorContent(arrival)
            }
        }
    }
}

@Composable
private fun RouteArrivalContent(positions: BusApproachPositions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${positions.routeNumber.value}번",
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
                if (index > 0) {
                    HorizontalDivider()
                }
                BusContent(index = index, bus = bus)
            }
        }
    }
}

@Composable
private fun RouteErrorContent(arrival: BusRouteArrival.Failed) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${arrival.route.routeNumber.value}번",
                style = MaterialTheme.typography.titleMedium,
            )
            ErrorContent(arrival.throwable)
        }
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

private fun Int.formatSeconds(): String {
    val minutes = this / 60
    val seconds = this % 60
    return if (minutes > 0) {
        "${minutes}분 ${seconds}초"
    } else {
        "${seconds}초"
    }
}

private sealed interface BusArrivalUiState {
    data object Loading : BusArrivalUiState
    data class Loaded(val board: BusArrivalBoard) : BusArrivalUiState
    data class Failed(val throwable: Throwable) : BusArrivalUiState
}

private val SeoulStop09168ArrivalsQuery = BusArrivalQuery(
    city = TransitCity(
        displayName = "서울특별시",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    ),
    stop = TransitStopRef(
        displayId = "09168",
        displayName = "정류장 09168",
        providerIds = ProviderStopIds(seoulArsId = "09168"),
    ),
    routes = listOf(
        TransitRouteRef(
            routeNumber = RouteNumber("104"),
            providerIds = ProviderRouteIds(seoulBusRouteId = "100100009"),
        ),
        TransitRouteRef(
            routeNumber = RouteNumber("109"),
            providerIds = ProviderRouteIds(seoulBusRouteId = "100100014"),
        ),
        TransitRouteRef(
            routeNumber = RouteNumber("152"),
            providerIds = ProviderRouteIds(seoulBusRouteId = "100100031"),
        ),
    ),
    maxVehiclesPerRoute = 2,
)

@Preview(showBackground = true)
@Composable
private fun TransitBoardHomePreview() {
    TransitBoardTheme {
        ArrivalBoardContent(
            BusArrivalBoard(
                city = SeoulStop09168ArrivalsQuery.city,
                stop = SeoulStop09168ArrivalsQuery.stop,
                arrivals = SeoulStop09168ArrivalsQuery.routes.mapIndexed { index, route ->
                    BusRouteArrival.Loaded(
                        route = route,
                        positions = previewPositions(route = route, index = index),
                    )
                },
            ),
        )
    }
}

private fun previewPositions(
    route: TransitRouteRef,
    index: Int,
): BusApproachPositions =
    BusApproachPositions(
        provider = BusDataProvider.SEOUL,
        city = SeoulStop09168ArrivalsQuery.city,
        routeNumber = route.routeNumber,
        stop = SeoulStop09168ArrivalsQuery.stop,
        providerRouteId = "preview-${route.routeNumber.value}",
        targetStopOrder = 12 + index,
        vehicles = listOf(
            previewBus(
                route = route,
                busIndex = 1,
                stopsAway = 1,
                secondsAway = 120 + index * 30,
            ),
            previewBus(
                route = route,
                busIndex = 2,
                stopsAway = 3,
                secondsAway = 420 + index * 60,
            ),
        ),
        fetchedAtMillis = 0L,
    )

private fun previewBus(
    route: TransitRouteRef,
    busIndex: Int,
    stopsAway: Int,
    secondsAway: Int,
): ApproachingBus =
    ApproachingBus(
        vehicleId = "${route.routeNumber.value}-$busIndex",
        plateNumber = null,
        currentStopId = "preview-stop-$busIndex",
        currentStopName = "Preview stop $busIndex",
        currentStopOrder = 12 - stopsAway,
        stopsAway = stopsAway,
        latitude = null,
        longitude = null,
        routeType = "3",
        arrivalMessage = "${secondsAway / 60}분 후 도착",
        estimatedArrivalSeconds = secondsAway,
    )
