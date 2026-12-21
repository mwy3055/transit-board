package com.hsk.transitboard.stoporderpreview

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hsk.transitboard.TransitBoardTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// UI proposals only. All edits stay in memory; no repository, storage, location or network access.
enum class StopOrderConcept { Dedicated, Inline, Menu }

private data class SampleStop(
    val id: String,
    val name: String,
    val routes: List<String>,
    val groups: Set<String>,
    val nearby: String? = null,
)

private val SampleStops = listOf(
    SampleStop("09168", "송천초등학교.미아뉴타운입구", listOf("104", "109"), setOf("출근"), "가장 가까움 · 약 120 m"),
    SampleStop("02007", "서울역버스환승센터", listOf("151", "152"), setOf("출근", "퇴근")),
    SampleStop("02128", "시청앞", listOf("150", "172"), setOf("퇴근")),
    SampleStop("01014", "종로2가", listOf("143"), setOf("출근")),
    SampleStop("02152", "광화문", listOf("601", "700"), setOf("퇴근")),
    SampleStop("09012", "미아사거리역", listOf("100"), setOf("출근", "퇴근")),
)

@Preview(name = "01 · 전용 순서 편집 화면 (추천)", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun DedicatedStopOrderPreview() {
    TransitBoardTheme { StopOrderDemo(StopOrderConcept.Dedicated) }
}

@Preview(name = "02 · 목록 안에서 접힌 카드 드래그", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun InlineStopOrderPreview() {
    TransitBoardTheme { StopOrderDemo(StopOrderConcept.Inline) }
}

@Preview(name = "03 · 카드 메뉴에서 위·아래 이동", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun MenuStopOrderPreview() {
    TransitBoardTheme { StopOrderDemo(StopOrderConcept.Menu) }
}

@Preview(name = "00 · 순서 편집 진입", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun StopOrderEntryPreview() {
    TransitBoardTheme { StopOrderDemo(StopOrderConcept.Dedicated, initiallyEditing = false) }
}

@Preview(name = "세 가지 시안 비교", showBackground = true, widthDp = 1200, heightDp = 892)
@Composable
fun StopOrderComparisonPreview() {
    MaterialTheme {
        Row(
            Modifier.fillMaxSize().background(Color(0xFFECE9F0)).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StopOrderConcept.entries.forEachIndexed { index, concept ->
                Column(Modifier.weight(1f)) {
                    Text(
                        listOf("01  전용 편집 화면 · 추천", "02  목록 안에서 편집", "03  카드 메뉴로 이동")[index],
                        Modifier.padding(start = 4.dp, bottom = 12.dp),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(20.dp)) {
                        TransitBoardTheme { StopOrderDemo(concept) }
                    }
                }
            }
        }
    }
}

@Preview(name = "전용 편집 · 큰 글씨", showBackground = true, widthDp = 384, heightDp = 832, fontScale = 1.3f)
@Composable
fun LargeFontStopOrderPreview() {
    TransitBoardTheme { StopOrderDemo(StopOrderConcept.Dedicated) }
}

@Preview(name = "완료 알림 · 전체 폭 / 왼쪽 정렬", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun StopOrderCompletionFeedbackPreview() {
    TransitBoardTheme {
        StopOrderDemo(StopOrderConcept.Dedicated, initiallyEditing = false, initiallyShowOrderFeedback = true)
    }
}

@Preview(name = "완료 알림 · 큰 글씨", showBackground = true, widthDp = 384, heightDp = 832, fontScale = 1.3f)
@Composable
fun LargeFontStopOrderCompletionFeedbackPreview() {
    TransitBoardTheme {
        StopOrderDemo(StopOrderConcept.Dedicated, initiallyEditing = false, initiallyShowOrderFeedback = true)
    }
}

@Composable
fun StopOrderDemo(
    concept: StopOrderConcept,
    initiallyEditing: Boolean = true,
    initiallyShowOrderFeedback: Boolean = false,
) {
    var savedStops by remember { mutableStateOf(SampleStops) }
    var draftStops by remember { mutableStateOf(savedStops) }
    var editing by remember { mutableStateOf(initiallyEditing && concept != StopOrderConcept.Menu) }
    var selectedGroup by remember { mutableStateOf("전체") }
    var menuStopId by remember { mutableStateOf<String?>(if (initiallyEditing && concept == StopOrderConcept.Menu) "02007" else null) }
    val snackbars = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var orderFeedbackVisible by remember { mutableStateOf(initiallyShowOrderFeedback) }
    var orderFeedbackVersion by remember { mutableIntStateOf(0) }
    val accessibilityManager = LocalAccessibilityManager.current

    LaunchedEffect(orderFeedbackVersion, orderFeedbackVisible) {
        if (orderFeedbackVisible) {
            val duration = accessibilityManager?.calculateRecommendedTimeoutMillis(
                originalTimeoutMillis = 2_500L,
                containsIcons = false,
                containsText = true,
                containsControls = false,
            ) ?: 2_500L
            delay(duration)
            orderFeedbackVisible = false
        }
    }

    fun move(stops: List<SampleStop>, from: Int, to: Int): List<SampleStop> {
        if (from !in stops.indices || to !in stops.indices || from == to) return stops
        return stops.toMutableList().apply { add(to, removeAt(from)) }
    }
    fun beginEditing() {
        orderFeedbackVisible = false
        draftStops = savedStops
        editing = true
        menuStopId = null
    }
    fun cancelEditing() { editing = false }
    fun finishEditing() {
        savedStops = draftStops
        editing = false
        orderFeedbackVersion += 1
        orderFeedbackVisible = true
    }
    fun quickMove(stop: SampleStop, destination: Int) {
        val before = savedStops
        val from = savedStops.indexOfFirst { it.id == stop.id }
        savedStops = move(savedStops, from, destination)
        menuStopId = null
        scope.launch {
            snackbars.currentSnackbarData?.dismiss()
            val result = snackbars.showSnackbar("기본 순서를 바꿨어요", "실행 취소")
            if (result == SnackbarResult.ActionPerformed) savedStops = before
        }
    }

    BackHandler(enabled = editing) { cancelEditing() }
    val dedicated = editing && concept != StopOrderConcept.Inline
    val visibleStops = if (editing) draftStops else savedStops
        .filter { selectedGroup == "전체" || selectedGroup in it.groups }
        // Match current app: nearby stops appear first, independently of the saved base order.
        .sortedBy { if (it.nearby != null) 0 else 1 }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbars) },
        bottomBar = {
            if (dedicated) {
                Surface(shadowElevation = 4.dp) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
                        Button(onClick = ::finishEditing, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("완료", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else if (!editing) {
                Column(Modifier.fillMaxWidth()) {
                    StopOrderCompletionFeedback(feedbackVisible = orderFeedbackVisible)
                    NavigationBar {
                        NavigationBarItem(
                            selected = true,
                            onClick = {},
                            icon = { Icon(Icons.Default.DirectionsBus, null) },
                            label = { Text("도착 정보") },
                        )
                        NavigationBarItem(
                            selected = false,
                            onClick = { scope.launch { snackbars.showSnackbar("순서 변경 시안의 샘플 화면이에요") } },
                            icon = { Icon(Icons.Default.Search, null) },
                            label = { Text("검색 / 추가") },
                        )
                    }
                }
            } else {
                Text(
                    "길게 누른 뒤 위아래로 옮겨 주세요",
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        floatingActionButton = {
            if (!editing && menuStopId == null) {
                SmallFloatingActionButton(
                    onClick = { scope.launch { snackbars.showSnackbar("도착 정보를 갱신했어요") } },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ) { Icon(Icons.Default.Refresh, "도착 정보 새로고침") }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when {
                dedicated -> {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = ::cancelEditing) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "순서 편집 취소") }
                        Text("정류장 순서", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = ::cancelEditing) { Text("취소") }
                    }
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("자주 보는 정류장부터", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("오른쪽 손잡이를 길게 눌러 순서를 바꾸세요.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OrderNotice(Modifier.padding(horizontal = 20.dp))
                    Text("전체 정류장 ${draftStops.size}개", Modifier.padding(start = 20.dp, top = 18.dp, bottom = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                editing -> {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = ::cancelEditing) { Text("취소") }
                        Text("순서 편집", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Button(onClick = ::finishEditing) { Text("완료") }
                    }
                    GroupTabs("전체", false) {}
                    OrderNotice(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                    Text("전체 기본 순서 · 정류장 ${draftStops.size}개", Modifier.padding(start = 20.dp, top = 10.dp, bottom = 10.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("도착 정보", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Box {
                            TextButton(onClick = { menuStopId = if (menuStopId == "screen") null else "screen" }) {
                                Icon(Icons.Default.Tune, null, Modifier.size(18.dp))
                                Text("관리", Modifier.padding(start = 6.dp))
                            }
                            DropdownMenu(expanded = menuStopId == "screen", onDismissRequest = { menuStopId = null }) {
                                DropdownMenuItem(text = { Text("정류장 순서 편집") }, onClick = ::beginEditing, leadingIcon = { Icon(Icons.Default.SwapVert, null) })
                                DropdownMenuItem(text = { Text("그룹 관리") }, onClick = { menuStopId = null; scope.launch { snackbars.showSnackbar("전체 · 출근 · 퇴근 그룹을 보여주는 시안이에요") } }, leadingIcon = { Icon(Icons.Default.FolderOpen, null) })
                            }
                        }
                    }
                    Text("방금 갱신", Modifier.padding(start = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    GroupTabs(selectedGroup, true) { selectedGroup = it; menuStopId = null }
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("정류장 ${visibleStops.size}개 · 노선 ${visibleStops.sumOf { it.routes.size }}개", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (concept != StopOrderConcept.Menu) {
                            TextButton(onClick = ::beginEditing) { Text("순서 편집") }
                        }
                    }
                }
            }
            if (editing) {
                DraggableStopList(
                    stops = draftStops,
                    compact = dedicated,
                    modifier = Modifier.weight(1f),
                    onMove = { from, to -> draftStops = move(draftStops, from, to) },
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 80.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(visibleStops, key = { _, stop -> stop.id }) { _, stop ->
                        ArrivalSampleCard(
                            stop = stop,
                            menuOpen = menuStopId == stop.id,
                            onMenu = { menuStopId = stop.id },
                            onDismiss = { menuStopId = null },
                            index = savedStops.indexOfFirst { it.id == stop.id },
                            count = savedStops.size,
                            canQuickMove = selectedGroup == "전체",
                            onMove = { destination -> quickMove(stop, destination) },
                            onEditAll = ::beginEditing,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StopOrderCompletionFeedback(feedbackVisible: Boolean) {
    val inspectionMode = LocalInspectionMode.current
    val feedbackVisibility = remember { MutableTransitionState(inspectionMode && feedbackVisible) }
    feedbackVisibility.targetState = feedbackVisible
    // Scaffold places the FAB above this full-width bottom-bar feedback as its height animates.
    AnimatedVisibility(
        modifier = Modifier.fillMaxWidth(),
        visibleState = feedbackVisibility,
        enter = expandVertically(animationSpec = tween(220), expandFrom = Alignment.Bottom) +
            fadeIn(animationSpec = tween(180)),
        exit = shrinkVertically(animationSpec = tween(180), shrinkTowards = Alignment.Bottom) +
            fadeOut(animationSpec = tween(120)),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 2.dp,
        ) {
            Text(
                "정류장 순서를 수정했어요",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Start,
            )
        }
    }
}
@Composable
private fun GroupTabs(selected: String, enabled: Boolean, onSelect: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf("전체", "출근", "퇴근").forEach { name ->
            val chosen = name == selected
            Surface(
                onClick = { onSelect(name) },
                enabled = enabled,
                shape = RoundedCornerShape(24.dp),
                color = if (chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                contentColor = if (chosen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Text(
                    name, Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun OrderNotice(modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Default.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("모든 그룹에 같은 기본 순서가 적용돼요.", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text("가까운 정류장 최대 2개는 먼저 보여요.\n나머지는 저장한 순서로 표시돼요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
private fun DraggableStopList(
    stops: List<SampleStop>,
    compact: Boolean,
    modifier: Modifier,
    onMove: (Int, Int) -> Unit,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val currentStops by rememberUpdatedState(stops)
    val currentMove by rememberUpdatedState(onMove)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val edgeSizePx = with(density) { 64.dp.toPx() }
    val maxScrollPxPerSecond = with(density) { 600.dp.toPx() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    // This top is in viewport pixels, independently of the item's logical slot.
    var draggedTop by remember { mutableFloatStateOf(0f) }
    var draggedHeight by remember { mutableFloatStateOf(0f) }
    var pendingMoveTarget by remember { mutableStateOf<Int?>(null) }
    var settlingId by remember { mutableStateOf<String?>(null) }
    var settleFromTop by remember { mutableFloatStateOf(0f) }
    var settleProgress by remember { mutableFloatStateOf(1f) }
    var actionsId by remember { mutableStateOf<String?>(null) }

    fun moveBy(id: String, delta: Int): Boolean {
        val index = currentStops.indexOfFirst { it.id == id }
        val destination = index + delta
        if (destination !in currentStops.indices) return false
        currentMove(index, destination)
        scope.launch { listState.animateScrollToItem(destination) }
        return true
    }

    fun moveDraggedItemIfNeeded(id: String) {
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.key == id } ?: return
        val index = currentStops.indexOfFirst { it.id == id }
        // The list data can change before LazyColumn has remeasured the new order.
        val pending = pendingMoveTarget
        if (pending != null) {
            if (index != pending || item.index != pending) return
            pendingMoveTarget = null
        }
        if (index < 0 || item.index != index) return
        val translation = draggedTop - item.offset
        val adjacentIndex = when {
            translation > 0f -> index + 1
            translation < 0f -> index - 1
            else -> return
        }
        val adjacent = info.visibleItemsInfo.firstOrNull { it.index == adjacentIndex } ?: return
        val center = adjacent.offset + adjacent.size / 2f
        val crossesCenter = if (translation > 0f) {
            draggedTop + draggedHeight > center
        } else {
            draggedTop < center
        }
        if (!crossesCenter) return

        // Keep the same viewport slot instead of following a moved first-visible key.
        listState.requestScrollToItem(
            listState.firstVisibleItemIndex,
            listState.firstVisibleItemScrollOffset,
        )
        pendingMoveTarget = adjacentIndex
        currentMove(index, adjacentIndex)
        // Do not compensate draggedTop here. The graphics layer subtracts the latest slot.
    }

    fun finishDrag() {
        val id = draggingId ?: return
        pendingMoveTarget = null
        settleFromTop = draggedTop
        settleProgress = 0f
        settlingId = id
        draggingId = null
    }

    LaunchedEffect(settlingId) {
        val id = settlingId ?: return@LaunchedEffect
        androidx.compose.animation.core.animate(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = androidx.compose.animation.core.tween<Float>(durationMillis = 180),
        ) { value, _ -> settleProgress = value }
        if (settlingId == id) settlingId = null
    }

    // One frame-driven scroll job also continues when the finger rests near an edge.
    LaunchedEffect(draggingId) {
        val id = draggingId ?: return@LaunchedEffect
        var previousFrame = withFrameNanos { it }
        while (draggingId == id) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, .032f)
            previousFrame = frame
            val info = listState.layoutInfo
            val center = draggedTop + draggedHeight / 2f
            val speed = when {
                center < info.viewportStartOffset + edgeSizePx ->
                    -((info.viewportStartOffset + edgeSizePx - center) / edgeSizePx).coerceIn(0f, 1f)
                center > info.viewportEndOffset - edgeSizePx ->
                    ((center - info.viewportEndOffset + edgeSizePx) / edgeSizePx).coerceIn(0f, 1f)
                else -> 0f
            }
            if (speed != 0f) {
                listState.scroll { scrollBy(speed * maxScrollPxPerSecond * seconds) }
            }
            moveDraggedItemIfNeeded(id)
        }
    }

    LazyColumn(
        modifier.fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
    ) {
        itemsIndexed(stops, key = { _, stop -> stop.id }) { index, stop ->
            val active = draggingId == stop.id
            val settling = settlingId == stop.id
            val floating = active || settling
            val elevation by animateFloatAsState(
                if (floating) 8f else if (compact) 0f else 1f,
                label = "drag elevation",
            )
            Surface(
                modifier = Modifier.fillMaxWidth()
                    .animateItem(
                        fadeInSpec = null,
                        fadeOutSpec = null,
                        placementSpec = if (floating) null else androidx.compose.animation.core.tween(180),
                    )
                    .zIndex(if (floating) 1f else 0f)
                    .graphicsLayer {
                        val slotTop = listState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.key == stop.id }?.offset?.toFloat()
                        translationY = when {
                            slotTop == null -> 0f
                            draggingId == stop.id -> draggedTop - slotTop
                            settlingId == stop.id -> (settleFromTop - slotTop) * (1f - settleProgress)
                            else -> 0f
                        }
                    }
                    .semantics {
                        stateDescription = "${index + 1}번째, 전체 ${stops.size}개 정류장"
                        customActions = listOf(
                            CustomAccessibilityAction("위로 이동") { moveBy(stop.id, -1) },
                            CustomAccessibilityAction("아래로 이동") { moveBy(stop.id, 1) },
                        )
                    },
                shape = RoundedCornerShape(if (compact) 12.dp else 8.dp),
                color = if (floating) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                shadowElevation = elevation.dp,
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = if (compact) 80.dp else 94.dp)
                        .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (compact) {
                        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                            Text("${index + 1}", Modifier.widthIn(min = 30.dp).padding(vertical = 7.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stop.name, style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("서울 · ${stop.id} · ${stop.routes.size}개 노선",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!compact) Text(stop.routes.joinToString("   "),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Box {
                        IconButton(
                            onClick = { actionsId = stop.id },
                            modifier = Modifier.pointerInput(stop.id) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        val item = listState.layoutInfo.visibleItemsInfo
                                            .firstOrNull { it.key == stop.id }
                                        if (item != null) {
                                            pendingMoveTarget = null
                                            settlingId = null
                                            draggedTop = item.offset.toFloat()
                                            draggedHeight = item.size.toFloat()
                                            draggingId = stop.id
                                            actionsId = null
                                        }
                                    },
                                    onDragCancel = ::finishDrag,
                                    onDragEnd = ::finishDrag,
                                    onDrag = { change, amount ->
                                        change.consume()
                                        if (draggingId == stop.id) {
                                            draggedTop += amount.y
                                            moveDraggedItemIfNeeded(stop.id)
                                        }
                                    },
                                )
                            },
                        ) {
                            Icon(Icons.Default.DragHandle,
                                "${stop.name} 순서 이동. 길게 눌러 드래그하거나 눌러 이동 메뉴 열기",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        DropdownMenu(expanded = actionsId == stop.id, onDismissRequest = { actionsId = null }) {
                            DropdownMenuItem(text = { Text("위로 이동") }, enabled = index > 0,
                                onClick = { moveBy(stop.id, -1); actionsId = null },
                                leadingIcon = { Icon(Icons.Default.ArrowUpward, null) })
                            DropdownMenuItem(text = { Text("아래로 이동") }, enabled = index < stops.lastIndex,
                                onClick = { moveBy(stop.id, 1); actionsId = null },
                                leadingIcon = { Icon(Icons.Default.ArrowDownward, null) })
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun ArrivalSampleCard(
    stop: SampleStop,
    menuOpen: Boolean,
    onMenu: () -> Unit,
    onDismiss: () -> Unit,
    index: Int,
    count: Int,
    canQuickMove: Boolean,
    onMove: (Int) -> Unit,
    onEditAll: () -> Unit,
) {
    var expanded by remember(stop.id) { mutableStateOf(true) }
    val accent = Color(0xFF176B50)
    ElevatedCard(
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = if (stop.nearby != null) Color(0xFFE5F3EB) else MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 14.dp)) {
            if (stop.nearby != null) {
                Surface(color = accent.copy(alpha = .12f), contentColor = accent, shape = RoundedCornerShape(99.dp)) {
                    Row(Modifier.padding(horizontal = 9.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Default.LocationOn, null, Modifier.size(15.dp))
                        Text(stop.nearby, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stop.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("서울 · ${stop.id} · ${stop.routes.size}개 노선", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton(onClick = onMenu, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.MoreVert, "${stop.name} 순서 메뉴") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = onDismiss, modifier = Modifier.widthIn(min = 224.dp, max = 264.dp)) {
                        Text("기본 순서 변경 · 모든 그룹 공통", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (canQuickMove) {
                        DropdownMenuItem(text = { Text("맨 위로 이동") }, leadingIcon = { Icon(Icons.Default.VerticalAlignTop, null) }, enabled = index > 0, onClick = { onMove(0) })
                        DropdownMenuItem(text = { Text("위로 한 칸") }, leadingIcon = { Icon(Icons.Default.ArrowUpward, null) }, enabled = index > 0, onClick = { onMove(index - 1) })
                        DropdownMenuItem(text = { Text("아래로 한 칸") }, leadingIcon = { Icon(Icons.Default.ArrowDownward, null) }, enabled = index < count - 1, onClick = { onMove(index + 1) })
                        HorizontalDivider()
                        } else {
                            Text("그룹에서도 같은 순서를 써요.\n전체 목록에서 순서를 바꿔 주세요.", Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("가까운 정류장 최대 2개는\n기본 순서보다 먼저 보여요.", Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        DropdownMenuItem(text = { Text("전체 순서 편집") }, leadingIcon = { Icon(Icons.Default.SwapVert, null) }, onClick = onEditAll)
                    }
                }
                IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(32.dp)) {
                    Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (expanded) "정류장 접기" else "정류장 펼치기")
                }
            }
            if (expanded) {
                stop.routes.forEachIndexed { routeIndex, route ->
                    HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 10.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .6f))
                    Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(route, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF335FAA))
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${3 + routeIndex * 4}분 후", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("${2 + routeIndex * 3}정류장 전 · 여유", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
