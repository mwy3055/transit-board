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
import com.hsk.transitboard.data.bus.BusApproachPositions
import com.hsk.transitboard.data.bus.BusApproachQuery
import com.hsk.transitboard.data.bus.BusDataProvider
import com.hsk.transitboard.data.bus.BusStopDataException
import com.hsk.transitboard.data.bus.BusStopDataStore
import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.SeoulBusStopDataStore
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitStopRef

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dataStore = BuildConfig.SEOUL_BUS_SERVICE_KEY
            .takeIf(String::isNotBlank)
            ?.let(::SeoulBusStopDataStore)

        setContent {
            TransitBoardTheme {
                TransitBoardHome(dataStore = dataStore)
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
private fun TransitBoardHome(dataStore: BusStopDataStore?) {
    var refreshCount by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<BusArrivalUiState>(BusArrivalUiState.Loading) }

    LaunchedEffect(refreshCount) {
        if (dataStore == null) {
            state = BusArrivalUiState.Failed(
                IllegalStateException(
                    "SEOUL_BUS_SERVICE_KEY가 비어 있습니다. local.properties에 ws.bus.go.kr 접근 권한이 있는 서울 버스 API 키를 추가하세요.",
                ),
            )
            return@LaunchedEffect
        }

        state = BusArrivalUiState.Loading
        state = runCatching {
            dataStore.getApproachingBuses(Seoul104AtStop09168Query)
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
        Text(text = "서울 104번 / 정류장 09168")
        Button(
            onClick = { refreshCount += 1 },
        ) {
            Text(text = "새로고침")
        }

        when (val currentState = state) {
            BusArrivalUiState.Loading -> Text(text = "불러오는 중...")
            is BusArrivalUiState.Loaded -> ArrivalContent(currentState.positions)
            is BusArrivalUiState.Failed -> ErrorContent(currentState.throwable)
        }
    }
}

@Composable
private fun ArrivalContent(positions: BusApproachPositions) {
    Text(text = "노선 ID: ${positions.providerRouteId}")
    Text(text = "정류장 순번: ${positions.targetStopOrder}")
    Text(text = "조회 시각(ms): ${positions.fetchedAtMillis}")

    if (positions.vehicles.isEmpty()) {
        Text(text = "도착 정보가 없습니다.")
        return
    }

    positions.vehicles.forEachIndexed { index, bus ->
        Spacer(modifier = Modifier.height(8.dp))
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
        is BusStopDataException -> when (val currentReason = reason) {
            is BusStopDataException.Reason.ApiRejected ->
                if (
                    currentReason.provider == BusDataProvider.SEOUL &&
                    currentReason.code == SEOUL_AUTH_FAILURE_CODE
                ) {
                    "서울 버스 API 키 인증 실패: local.properties의 SEOUL_BUS_SERVICE_KEY에 ws.bus.go.kr 접근 권한이 있는 키를 설정하세요. (${currentReason.providerMessage})"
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
    data class Loaded(val positions: BusApproachPositions) : BusArrivalUiState
    data class Failed(val throwable: Throwable) : BusArrivalUiState
}

private val Seoul104AtStop09168Query = BusApproachQuery(
    city = TransitCity(
        displayName = "서울특별시",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    ),
    routeNumber = RouteNumber("104"),
    stop = TransitStopRef(
        displayId = "09168",
        providerIds = ProviderStopIds(seoulArsId = "09168"),
    ),
)

@Preview(showBackground = true)
@Composable
private fun TransitBoardHomePreview() {
    TransitBoardTheme {
        ArrivalContent(
            BusApproachPositions(
                provider = com.hsk.transitboard.data.bus.BusDataProvider.SEOUL,
                city = Seoul104AtStop09168Query.city,
                routeNumber = Seoul104AtStop09168Query.routeNumber,
                stop = Seoul104AtStop09168Query.stop,
                providerRouteId = "100100009",
                targetStopOrder = 12,
                vehicles = listOf(
                    ApproachingBus(
                        vehicleId = "1234",
                        plateNumber = null,
                        currentStopId = "09168",
                        currentStopName = "이전정류장",
                        currentStopOrder = 11,
                        stopsAway = 1,
                        latitude = null,
                        longitude = null,
                        routeType = "3",
                        arrivalMessage = "3분 12초 후 도착",
                        estimatedArrivalSeconds = 192,
                    ),
                ),
                fetchedAtMillis = 0L,
            ),
        )
    }
}
