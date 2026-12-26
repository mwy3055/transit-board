package com.hsk.transitboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitSearchRepository
import com.hsk.transitboard.data.bus.TransitStopCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun StopDetail(
    stop: TransitStopCandidate,
    repository: TransitSearchRepository,
    savedPairs: List<SavedTransitRouteStopPair>,
    toggle: TogglePair,
    open: (SearchPage) -> Unit,
    back: () -> Unit,
) {
    var request by remember(stop) { mutableIntStateOf(0) }
    var state by remember(stop) { mutableStateOf(loadingStopRoutePickerState(request, stop)) }
    LaunchedEffect(stop, request) {
        val id = request
        state = loadingStopRoutePickerState(id, stop)
        state = try {
            val options = withContext(Dispatchers.IO) { repository.getRouteOptionsForStop(stop) }
            state.withLoadedRouteOptions(id, options) ?: state
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            state.withRouteLoadFailure(id, "경유 노선을 불러오지 못했어요") ?: state
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BackButton(back)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stop.displayName, Modifier.semantics { heading() }, fontWeight = FontWeight.Bold,
                    fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                SecondaryLine("${stop.stop.displayId} · ${stop.city.displayName}")
                if (stop.directionHints.isNotEmpty()) SecondaryLine(stop.directionText())
            }
            IconButton(onClick = { request++ }, enabled = !state.isLoading) {
                Icon(Icons.Default.Refresh, "도착 정보 새로고침")
            }
        }
        val options = state.routeOptions
        val error = state.loadErrorMessage
        when {
            state.isLoading -> SearchNotice("경유 노선을 불러오는 중", loading = true)
            error != null -> SearchNotice(error, onRetry = { request++ })
            options.isEmpty() -> SearchNotice("경유 노선이 없어요", "정류장 번호와 방향을 확인해 주세요.")
            else -> {
                SectionTitle("경유 노선", options.size)
                val labels = remember(options) { routeCandidateDisplayTexts(options.map { it.route }) }
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(options) { i, option ->
                        val route = option.route
                        val destination = labels[i].label
                        val preview = option.arrivalPreview
                        val arrivals = listOfNotNull(preview?.primaryMessage, preview?.secondaryMessage)
                            .map { it.trim() }.filter { it.isNotBlank() }
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f)
                                .clickable(onClickLabel = "노선 보기") { open(SearchPage.Route(route, stop)) }
                                .padding(vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    RouteBadge(route)
                                    routeTypeDisplayLabel(route.route)?.let {
                                        Text(it, color = SearchMuted, fontSize = 12.sp)
                                    }
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(if (destination == route.city.displayName) destination else "$destination 방면",
                                        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(preview.toStopRoutePickerArrivalText(),
                                        color = if (arrivals.isEmpty()) SearchMuted else Color(0xFFC1362D),
                                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    arrivals.getOrNull(1)?.let { SecondaryLine("다음  $it") }
                                }
                                Chevron()
                            }
                            SaveStar(stop.pairWith(route), savedPairs, toggle)
                        }
                        HorizontalDivider(Modifier.padding(start = 16.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun BackButton(back: () -> Unit) {
    IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로 가기") }
}

@Composable
internal fun SaveStar(
    pair: TransitRouteStopPair,
    savedPairs: List<SavedTransitRouteStopPair>,
    toggle: TogglePair,
) {
    val saved = remember(pair, savedPairs) { findSavedTransitPair(savedPairs, pair) }
    val label = "${pair.stop.displayName ?: pair.stop.displayId} ${pair.route.routeNumber.value}번"
    IconToggleButton(checked = saved != null, onCheckedChange = { toggle(pair, saved) }) {
        if (saved == null) {
            Icon(Icons.Default.StarBorder, "$label 도착 정보에 추가", tint = SearchMuted)
        } else {
            Icon(Icons.Default.Star, "$label 저장 해제", tint = Color(0xFFDD8400))
        }
    }
}
