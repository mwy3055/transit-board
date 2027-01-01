package com.hsk.transitboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hsk.transitboard.data.bus.GeoCoordinate
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitStopCandidate
import kotlin.math.roundToInt

internal val SearchBlue = Color(0xFF1164DB)
internal val SearchInk = Color(0xFF192231)
internal val SearchMuted = Color(0xFF606C7C)
internal val SearchLine = Color(0xFFE5EAF0)
internal val SearchLight = Color(0xFFF4F7FA)
internal val SearchTint = Color(0xFFEAF3FF)

private enum class ResultFilter(val label: String) { All("전체"), Routes("노선"), Stops("정류장") }

@Composable
internal fun SearchHome(
    session: SearchSession,
    saved: List<SavedTransitRouteStopPair>,
    currentLocation: GeoCoordinate?,
    sample: Boolean,
    onRetry: () -> Unit,
    onOpen: (SearchPage) -> Unit,
) {
    val query = session.input.trim()
    val result = session.results
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var filter by rememberSaveable(query.isEmpty()) { mutableStateOf(ResultFilter.All) }
    val list = key(query, filter) { rememberLazyListState() }
    LaunchedEffect(list.isScrollInProgress) {
        if (list.isScrollInProgress) focus.clearFocus()
    }
    fun submit() {
        focus.clearFocus()
        session.recordQuery()
        if (session.failed) onRetry()
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = session.input,
            onValueChange = session::edit,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
                .focusRequester(requester),
            placeholder = { Text("버스 번호, 정류장명 또는 번호", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = {
                Icon(Icons.Default.Search, null, Modifier.size(26.dp), tint = SearchBlue)
            },
            trailingIcon = if (session.input.isEmpty()) null else ({
                IconButton(onClick = {
                    session.edit("")
                    requester.requestFocus()
                }) { Icon(Icons.Default.Cancel, "검색어 지우기", tint = SearchMuted) }
            }),
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = SearchBlue),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
        )
        if (query.isNotEmpty()) {
            PrimaryTabRow(selectedTabIndex = filter.ordinal) {
                ResultFilter.entries.forEach { tab ->
                    val count = when (tab) {
                        ResultFilter.All -> null
                        ResultFilter.Routes -> result?.routes?.size
                        ResultFilter.Stops -> result?.stops?.size
                    }
                    Tab(
                        selected = tab == filter,
                        onClick = { focus.clearFocus(); filter = tab },
                        selectedContentColor = SearchBlue,
                        unselectedContentColor = SearchMuted,
                        text = {
                            Text(
                                if (count == null) tab.label else "${tab.label}  $count",
                                fontWeight = if (tab == filter) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        },
                    )
                }
            }
        }
        if (sample) {
            Text("예시 데이터 · 서울 버스 API 키가 필요해요", color = SearchMuted, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().background(SearchLight).padding(horizontal = 20.dp, vertical = 8.dp))
        }
        when {
            query.isEmpty() -> LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                shortcuts(session, saved, onOpen)
            }
            session.failed -> SearchNotice("검색하지 못했어요", "네트워크와 API 이용 권한을 확인해 주세요.", onRetry = onRetry)
            result == null -> SearchNotice("검색 중", loading = true)
            else -> {
                val routes = if (filter == ResultFilter.Stops) emptyList() else result.routes
                val stops = if (filter == ResultFilter.Routes) emptyList() else result.stops
                if (routes.isEmpty() && stops.isEmpty()) {
                    val hasOther = result.routes.isNotEmpty() || result.stops.isNotEmpty()
                    SearchNotice(
                        if (hasOther) "${filter.label} 결과가 없어요" else "검색 결과가 없어요",
                        if (hasOther) "다른 분류에 검색 결과가 있어요." else "노선 번호나 정류장 이름을 확인해 주세요.",
                        action = if (hasOther) "전체 보기" else "다시 검색",
                        onRetry = {
                            if (hasOther) filter = ResultFilter.All else requester.requestFocus()
                        },
                    )
                } else {
                    val labels = remember(routes) { routeSearchResultDisplayTexts(routes) }
                    val stopsFirst = stops.any { it.stop.displayId == query || it.displayName == query } ||
                        query.none(Char::isDigit)
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                        fun LazyListScope.stopRows() {
                            if (stops.isEmpty()) return
                            if (filter == ResultFilter.All && routes.isNotEmpty()) item { SectionTitle("정류장") }
                            items(stops) { stop ->
                                StopResult(stop, query, currentLocation) { onOpen(SearchPage.Stop(stop)) }
                            }
                        }
                        if (stopsFirst) stopRows()
                        if (routes.isNotEmpty()) {
                            if (filter == ResultFilter.All && stops.isNotEmpty()) item { SectionTitle("버스 노선") }
                            itemsIndexed(routes) { i, route ->
                                RouteResult(route, labels[i]) { onOpen(SearchPage.Route(route)) }
                            }
                        }
                        if (!stopsFirst) stopRows()
                    }
                }
            }
        }
    }
}

private fun LazyListScope.shortcuts(
    session: SearchSession,
    saved: List<SavedTransitRouteStopPair>,
    onOpen: (SearchPage) -> Unit,
) {
    if (session.recent.isNotEmpty()) {
        item { SectionTitle("최근 검색") }
        items(session.recent) { query ->
            Suggestion(Icons.Default.History, query, null) { session.edit(query) }
        }
    }
    if (saved.isNotEmpty()) {
        item { SectionTitle("저장한 노선", saved.size) }
        items(saved, key = { it.id }) { pair ->
            val route = TransitRouteCandidate(pair.routeCity, pair.route)
            val anchor = TransitStopCandidate(pair.stopCity, pair.stop, stopLocation = pair.stopLocation)
            RouteResult(route, RouteCandidateDisplayText(anchor.displayName, pair.stop.displayId)) {
                onOpen(SearchPage.Route(route, anchor))
            }
        }
    } else {
        item { SectionTitle("이렇게 검색해 보세요") }
        item { Suggestion(Icons.Default.DirectionsBus, "104", "버스 번호") { session.edit("104") } }
        item { Suggestion(Icons.Default.Place, "삼양동사거리", "정류장 이름") { session.edit("삼양동사거리") } }
        item { Suggestion(Icons.Default.Tag, "09168", "정류장 번호") { session.edit("09168") } }
        item {
            Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.StarBorder, null, Modifier.size(20.dp), tint = SearchMuted)
                Text("노선이나 정류장에서 별을 누르면 도착 정보에 추가돼요.", color = SearchMuted,
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Suggestion(icon: ImageVector, value: String, label: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RoundSymbol(icon)
        Text(value, Modifier.weight(1f), fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (label != null) Text(label, color = SearchMuted, fontSize = 14.sp)
        Icon(Icons.Default.NorthWest, null, Modifier.size(18.dp), tint = SearchMuted)
    }
}

@Composable
internal fun SectionTitle(title: String, count: Int? = null) {
    Row(Modifier.fillMaxWidth().background(SearchLight).padding(horizontal = 20.dp, vertical = 10.dp)
        .semantics { heading() }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        if (count != null) Text(count.toString(), color = SearchBlue, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun RouteBadge(route: TransitRouteCandidate) {
    val colors = resolveRouteBadgeColors(route.route)
    Text(
        routeDisplayNumber(route.route.routeNumber.value), color = colors.content,
        fontWeight = FontWeight.Bold, fontSize = 17.sp, textAlign = TextAlign.Center,
        modifier = Modifier.widthIn(64.dp, 108.dp).background(colors.container, RoundedCornerShape(9.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RouteResult(route: TransitRouteCandidate, label: RouteCandidateDisplayText, onClick: () -> Unit) {
    val region = routePickerHeaderText(route).region
    val metadata = listOfNotNull(routeTypeDisplayLabel(route.route), region, label.secondary)
        .distinct().filterNot { it == label.label || it == route.city.displayName && region != it }.joinToString(" · ")
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        RouteBadge(route)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val endpoints = label.label.split(" ↔ ", limit = 2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                endpoints.forEachIndexed { index, endpoint ->
                    Text(
                        if (index == 0 && endpoints.size > 1) "$endpoint ↔" else endpoint,
                        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (metadata.isNotBlank()) SecondaryLine(metadata)
        }
        Chevron()
    }
    HorizontalDivider(Modifier.padding(start = 18.dp))
}

@Composable
private fun StopResult(stop: TransitStopCandidate, query: String, location: GeoCoordinate?, onClick: () -> Unit) {
    val distance = if (location != null && stop.stopLocation != null) {
        val meters = haversineDistanceMeters(location, stop.stopLocation).roundToInt()
        if (meters < 1000) "${meters}m" else "${(meters / 100.0).roundToInt() / 10.0}km"
    } else null
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundSymbol(Icons.Default.Place)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(highlight(stop.displayName, query), fontWeight = FontWeight.SemiBold)
            val info = listOfNotNull(stop.stop.displayId, stop.city.displayName, distance).joinToString(" · ")
            Text(highlight(info, query), color = SearchMuted, style = MaterialTheme.typography.bodyMedium)
            if (stop.directionHints.isNotEmpty()) SecondaryLine(stop.directionText())
        }
        Chevron()
    }
    HorizontalDivider(Modifier.padding(start = 68.dp))
}

internal fun TransitStopCandidate.directionText() =
    directionHints.joinToString(" · ") { "${it.routeNumber} ${it.destination.removeSuffix("방면").trim()} 방면" }

internal fun highlight(value: String, query: String, matchColor: Color = SearchBlue) = buildAnnotatedString {
    append(value)
    val start = value.indexOf(query, ignoreCase = true)
    if (query.isNotBlank() && start >= 0) {
        addStyle(SpanStyle(color = matchColor, fontWeight = FontWeight.Bold), start, start + query.length)
    }
}

@Composable
private fun RoundSymbol(icon: ImageVector) {
    Icon(icon, null, Modifier.size(36.dp).background(SearchTint, CircleShape).padding(7.dp), tint = SearchBlue)
}

@Composable
internal fun Chevron() {
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = SearchMuted)
}

@Composable
internal fun SecondaryLine(value: String) {
    Text(value, color = SearchMuted, style = MaterialTheme.typography.bodyMedium,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun SearchNotice(
    title: String,
    body: String? = null,
    loading: Boolean = false,
    action: String = "다시 시도",
    onRetry: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 3.dp)
        else Icon(Icons.Default.SearchOff, null, Modifier.size(36.dp), tint = SearchMuted)
        Text(title, fontWeight = FontWeight.Bold)
        if (body != null) Text(body, color = SearchMuted, textAlign = TextAlign.Center)
        if (onRetry != null) TextButton(onClick = onRetry) { Text(action) }
    }
}
