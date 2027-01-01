package com.hsk.transitboard

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.hsk.transitboard.data.bus.RouteMarker
import com.hsk.transitboard.data.bus.RoutePoint
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitSearchRepository
import com.hsk.transitboard.data.bus.TransitStopCandidate
import com.hsk.transitboard.data.bus.routeMarkers
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class BusLocations(
    val markers: Map<RoutePoint, RouteMarker> = emptyMap(),
    val status: String = "위치 확인 중",
    val refreshing: Boolean = false,
    val supported: Boolean = true,
)

internal suspend fun pollBusLocations(
    route: TransitRouteCandidate,
    stops: List<TransitStopCandidate>,
    repository: TransitSearchRepository,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    publish: (BusLocations) -> Unit,
) {
    var previous = BusLocations()
    while (true) {
        publish(previous.copy(refreshing = true))
        previous = try {
            val updated = withTimeoutOrNull(15_000) {
                withContext(dispatcher) {
                    val positions = repository.getRoutePositions(route)
                        ?: return@withContext BusLocations(status = "위치 정보 미제공", supported = false)
                    val markers = stops.routeMarkers(positions)
                    val time = SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(Date())
                    val status = when {
                        positions.isEmpty() -> "표시할 버스 없음"
                        markers.isEmpty() -> "위치 확인 불가"
                        positions.any { it.fromArrival } -> "도착 정보 기준"
                        else -> "$time 기준"
                    }
                    BusLocations(markers, status)
                }
            }
            updated ?: BusLocations(status = "위치 조회 시간 초과")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            BusLocations(status = "위치 조회 실패")
        }
        publish(previous)
        if (!previous.supported) return
        delay(if (previous.markers.isEmpty()) 60_000 else 30_000)
    }
}

@Composable
internal fun RouteDetail(
    page: SearchPage.Route,
    repository: TransitSearchRepository,
    lifecycle: Lifecycle,
    savedPairs: List<SavedTransitRouteStopPair>,
    toggle: TogglePair,
    open: (SearchPage) -> Unit,
    back: () -> Unit,
) {
    val route = page.route
    val header = routePickerHeaderText(route)
    var failed by remember(route) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var find by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(route, retry) {
        if (page.stops != null) return@LaunchedEffect
        failed = false
        try {
            page.stops = withContext(Dispatchers.IO) { repository.getStopsForRoute(route) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    val items = page.stops
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BackButton { if (find) find = false else back() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RouteBadge(route)
                    SecondaryLine(listOfNotNull(header.region, routeTypeDisplayLabel(route.route)).distinct().joinToString(" · "))
                }
                val endpoints = header.routeSummary?.takeIf { it.contains("↔") } ?: items?.let { list ->
                    val end = list.firstOrNull { it.isTurnaround } ?: list.lastOrNull()
                    if (end == null || end.displayName == list.first().displayName) null
                    else "${list.first().displayName} → ${end.displayName}"
                }
                if (endpoints != null) Text(endpoints, fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (!items.isNullOrEmpty()) {
                IconButton(onClick = { find = !find }) {
                    if (find) Icon(Icons.Default.Close, "정류장 찾기 닫기")
                    else Icon(Icons.Default.Search, "노선에서 정류장 찾기")
                }
            }
        }
        when {
            failed -> SearchNotice("정류장을 불러오지 못했어요", onRetry = { retry++ })
            items == null -> SearchNotice("정류장을 불러오는 중", loading = true)
            items.isEmpty() -> SearchNotice("경유 정류장이 없어요", "다른 노선을 선택해 주세요.")
            else -> RouteTimeline(page, items, repository, lifecycle, savedPairs, toggle, open, find) { find = false }
        }
    }
}

internal fun List<TransitStopCandidate>.findStops(query: String): List<Int> {
    val term = query.trim()
    if (term.isEmpty()) return emptyList()
    return indices.filter { i ->
        this[i].displayName.contains(term, ignoreCase = true) || this[i].stop.displayId.contains(term, ignoreCase = true)
    }
}

@Composable
private fun RouteTimeline(
    page: SearchPage.Route,
    stops: List<TransitStopCandidate>,
    repository: TransitSearchRepository,
    lifecycle: Lifecycle,
    savedPairs: List<SavedTransitRouteStopPair>,
    toggle: TogglePair,
    open: (SearchPage) -> Unit,
    finding: Boolean,
    closeFind: () -> Unit,
) {
    val route = page.route
    var locations by remember { mutableStateOf(BusLocations()) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(route, lifecycle, refresh) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            pollBusLocations(route, stops, repository) { locations = it }
        }
    }

    val anchor = remember(stops, page.anchor) {
        page.anchor?.let { target ->
            stops.indexOfFirst { savedStopIdentity(it.city, it.stop) == savedStopIdentity(target.city, target.stop) }
        } ?: -1
    }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (anchor - 1).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val colors = resolveRouteBadgeColors(route.route)
    val line = colors.container
    val markers = locations.markers
    val rowLabels = remember(markers) { markers.seatLabelsInRows() }
    val labelsByStop = remember(rowLabels) { rowLabels.entries.groupBy { it.key.index } }
    var query by rememberSaveable { mutableStateOf("") }
    var cursor by rememberSaveable(query) { mutableIntStateOf(0) }
    val matches = remember(stops, query) { stops.findStops(query) }
    val match = if (finding) matches.getOrNull(cursor) else null
    LaunchedEffect(match) {
        if (match != null) list.scrollToItem(match)
    }
    fun jump(index: Int) {
        focus.clearFocus()
        scope.launch { list.animateScrollToItem(index) }
    }

    if (finding) {
        BackHandler(onBack = closeFind)
        val requester = remember { FocusRequester() }
        LaunchedEffect(Unit) { requester.requestFocus() }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.weight(1f).focusRequester(requester),
                singleLine = true,
                placeholder = { Text("정류장명 또는 번호", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                suffix = { if (query.isNotBlank()) Text(if (matches.isEmpty()) "없음" else "${cursor + 1}/${matches.size}") },
            )
            IconButton(enabled = matches.isNotEmpty(), onClick = {
                cursor = (cursor + matches.lastIndex) % matches.size
                jump(matches[cursor])
            }) { Icon(Icons.Default.KeyboardArrowUp, "이전 정류장") }
            IconButton(enabled = matches.isNotEmpty(), onClick = {
                cursor = (cursor + 1) % matches.size
                jump(matches[cursor])
            }) { Icon(Icons.Default.KeyboardArrowDown, "다음 정류장") }
        }
    } else {
        val turn = stops.indexOfFirst { it.isTurnaround }
        Row(Modifier.fillMaxWidth().background(SearchLight).heightIn(min = 44.dp).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (markers.isNotEmpty()) {
                TextButton(
                    onClick = {
                        val next = markers.keys.firstOrNull {
                            list.canScrollForward && it.index > list.firstVisibleItemIndex
                        } ?: markers.keys.first()
                        jump(next.index)
                    },
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    Icon(Icons.Default.DirectionsBus, null, Modifier.size(18.dp))
                    Text(" ${markers.values.sumOf { it.count }}대", fontWeight = FontWeight.Bold)
                    Icon(Icons.Default.ArrowDownward, "다음 버스 위치로 이동", Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp))
            }
            Text(locations.status, Modifier.weight(1f), fontSize = 13.sp, color = SearchMuted, maxLines = 2)
            if (turn > 0) {
                val afterTurn by remember(list, turn) {
                    derivedStateOf { list.firstVisibleItemIndex >= turn || !list.canScrollForward && list.canScrollBackward }
                }
                TextButton(onClick = { jump(if (afterTurn) 0 else turn) },
                    contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(if (afterTurn) "기점" else "회차점")
                }
            }
            if (locations.supported) {
                IconButton(onClick = { refresh++ }, enabled = !locations.refreshing) {
                    if (locations.refreshing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Refresh, "버스 위치 새로고침", Modifier.size(21.dp))
                }
            }
        }
    }
    val heights = remember(stops) { IntArray(stops.size) }
    val term = if (finding) query.trim() else ""
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            itemsIndexed(stops) { index, stop ->
                val marker = markers[RoutePoint(index)]
                val highlighted = if (finding) index == match else index == anchor
                val selectable = !stop.stop.providerIds.seoulArsId.isNullOrBlank()
                val tag = when {
                    stop.isTurnaround -> "회차"
                    index == 0 -> "기점"
                    index == stops.lastIndex -> "종점"
                    else -> null
                }
                val hint = listOfNotNull(tag, stop.stop.displayId, stop.direction?.let { "${it.removeSuffix("방면").trim()} 방면" })
                    .joinToString(" · ")
                Row(
                    Modifier.fillMaxWidth().onSizeChanged { heights[index] = it.height }
                        .background(if (highlighted) SearchTint else Color.White)
                        .drawBehind {
                            val x = routeLineX.toPx()
                            val y = size.height / 2
                            drawLine(line, Offset(x, if (index == 0) y else 0f),
                                Offset(x, if (index == stops.lastIndex) y else size.height), strokeWidth = 4.dp.toPx())
                            drawCircle(line, (if (tag != null) 9.dp else 7.dp).toPx(), Offset(x, y))
                            drawCircle(Color.White, 4.dp.toPx(), Offset(x, y))
                        }
                        .padding(end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(Modifier.weight(1f)
                        .then(if (selectable) Modifier.clickable(onClickLabel = "정류장 도착 정보") { open(SearchPage.Stop(stop)) } else Modifier)
                        .heightIn(min = stopRowMinHeight),
                        verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(railWidth))
                        Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(highlight(stop.displayName, term),
                                fontWeight = if (highlighted || marker != null) FontWeight.Bold else FontWeight.Medium,
                                color = if (highlighted) SearchBlue else SearchInk)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (marker != null) {
                                    Text(marker.label, color = SearchBlue, fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.bodySmall)
                                    Spacer(Modifier.width(7.dp))
                                }
                                Text(highlight(hint, term), color = SearchMuted,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            labelsByStop[index]?.forEach { (point, seats) ->
                                RouteSeats(point, seats)
                            }
                        }
                        if (selectable) Chevron()
                    }
                    SaveStar(stop.pairWith(route), savedPairs, toggle)
                }
            }
        }
        if (markers.isNotEmpty()) {
            BusMarkers(list, stops, heights, markers, rowLabels.keys, colors, Modifier.matchParentSize())
        }
    }
}

private val RouteMarker.label: String
    get() = when (atStop) {
        true -> "도착"
        false -> "이동 중"
        null -> "근처"
    }

// The list may have scrolled either end of a section just out of view. Use its
// last measured height, or the visible neighbour's height on a direct jump.
internal fun RoutePoint.centerY(visible: List<LazyListItemInfo>, heights: IntArray): Float? {
    val start = visible.firstOrNull { it.index == index }
    if (fraction == 0.0) return start?.let { it.offset + it.size / 2f }
    val end = visible.firstOrNull { it.index == index + 1 }
    val boundary = end?.offset ?: start?.let { it.offset + it.size } ?: return null
    val before = start?.size ?: heights[index].takeIf { it > 0 } ?: end?.size ?: return null
    val after = end?.size ?: heights[index + 1].takeIf { it > 0 } ?: before
    val startY = boundary - before / 2f
    val endY = boundary + after / 2f
    return (startY + (endY - startY) * fraction).toFloat()
}

private val stopRowMinHeight = 70.dp
private val railWidth = 64.dp
private val busIconHeight = 24.dp
private val seatGap = 2.dp

// Markers are in route order. Move only the text into the stop row when a
// single badge would cover another bus or several buses share a position.
internal fun Map<RoutePoint, RouteMarker>.seatLabelsInRows(): Map<RoutePoint, List<Int?>> {
    val points = keys.toList()
    val minGap = (busIconHeight + seatGap + seatBadgeHeight) / stopRowMinHeight
    fun close(i: Int, j: Int): Boolean {
        if (i < 0 || j > points.lastIndex) return false
        val distance = points[j].index - points[i].index + points[j].fraction - points[i].fraction
        return distance < minGap
    }
    return buildMap {
        points.forEachIndexed { i, point ->
            val seats = this@seatLabelsInRows.getValue(point).remainingSeats
            if (seats.all { it == null }) return@forEachIndexed
            if (seats.size == 1 && !close(i - 1, i) && !close(i, i + 1)) return@forEachIndexed
            put(point, seats)
        }
    }
}

@Composable
private fun RouteSeats(point: RoutePoint, seats: List<Int?>) {
    SeatBadgeRow {
        if (point.fraction > 0.0) {
            Text("구간 ${(point.fraction * 100).roundToInt()}%", color = SearchMuted,
                style = MaterialTheme.typography.bodySmall)
        }
        seats.forEach { count ->
            if (count == null) Text("정보 없음", color = SearchMuted, style = MaterialTheme.typography.bodySmall)
            else SeatBadge(count)
        }
    }
}

// Leave the stop names in place and reserve the left side of the rail for buses.
internal val routeLineX = railWidth - 16.dp

internal class BusBadgeLayout(val count: Int) {
    val countText = count.takeIf { it > 1 }?.toString()
    val width = if (countText == null) 24.dp else 36.dp
    val left = routeLineX - 10.dp - width
    // A single approaching or departing bus must not hide a group count.
    val zIndex = if (countText == null) 0f else 1f
}

@Composable
private fun BusMarkers(
    list: LazyListState,
    stops: List<TransitStopCandidate>,
    heights: IntArray,
    markers: Map<RoutePoint, RouteMarker>,
    seatsInRows: Set<RoutePoint>,
    colors: RouteBadgeColors,
    modifier: Modifier,
) {
    val points = remember(markers) { markers.keys.toList() }
    val layouts = remember(markers) { points.map { BusBadgeLayout(markers.getValue(it).count) } }
    Layout(
        modifier = modifier.clipToBounds(),
        content = {
            points.forEachIndexed { i, point ->
                val marker = markers.getValue(point)
                val start = stops[point.index].displayName
                val location = if (point.fraction == 0.0) "$start ${marker.label}" else {
                    val end = stops[point.index + 1].displayName
                    "${start}에서 $end 방면, 구간 약 ${(point.fraction * 100).roundToInt()}% 지점"
                }
                val seats = marker.remainingSeats.singleOrNull()?.takeUnless { point in seatsInRows }
                val description = "버스 ${marker.count}대, $location" + (seats?.let { ", 잔여 ${it}석" } ?: "")
                Column(
                    Modifier.clearAndSetSemantics { contentDescription = description },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(seatGap),
                ) {
                    BusBadge(layouts[i], colors)
                    if (seats != null) SeatBadge(seats, compact = true)
                }
            }
        },
    ) { measurables, constraints ->
        val badges = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            // Read scroll offsets only during placement. All badges share one clipped
            // layer so the following row cannot paint over a vehicle between stops.
            val visible = list.layoutInfo.visibleItemsInfo
            badges.forEachIndexed { i, badge ->
                val y = points[i].centerY(visible, heights) ?: return@forEachIndexed
                val layout = layouts[i]
                // Anchor the icon, not the combined height of the icon and seat count.
                val x = layout.left.roundToPx() + (layout.width.roundToPx() - badge.width) / 2
                badge.place(x, (y - busIconHeight.roundToPx() / 2f).roundToInt(), zIndex = layout.zIndex)
            }
        }
    }
}

@Composable
private fun BusBadge(
    layout: BusBadgeLayout,
    colors: RouteBadgeColors,
) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        Modifier.size(layout.width, busIconHeight)
            .background(colors.container, shape)
            .border(1.dp, Color.White, shape),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.absoluteOffset(x = layout.width / 2 - 1.dp).size(7.dp).rotate(45f).background(colors.container))
        Row(
            Modifier.padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.DirectionsBus, null, Modifier.size(16.dp), tint = colors.content)
            if (layout.countText != null) {
                BasicText(
                    layout.countText,
                    style = TextStyle(color = colors.content, fontWeight = FontWeight.Bold),
                    autoSize = TextAutoSize.StepBased(minFontSize = 5.sp, maxFontSize = 12.sp),
                    softWrap = false,
                    maxLines = 1,
                )
            }
        }
    }
}
