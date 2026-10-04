package com.hsk.transitboard

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderRouteIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitStopRef
import kotlinx.coroutines.launch

/** Edits the caller's draft; persistence and completion feedback belong to the caller. */
@Composable
internal fun StopOrderEditor(
    stops: List<SavedStopGroup>,
    isSaving: Boolean,
    errorMessage: String?,
    onMove: (Int, Int) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    canSave: Boolean = true,
    listName: String = "전체",
) {
    BackHandler {
        if (!isSaving) onCancel()
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compactHeader = maxHeight < 480.dp
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                Surface(shadowElevation = 4.dp) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = if (compactHeader) 8.dp else 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (errorMessage != null) {
                            Text(
                                text = errorMessage,
                                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Button(
                            onClick = onSave,
                            enabled = canSave && !isSaving,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                if (isSaving) "저장 중…" else "완료",
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onCancel, enabled = !isSaving) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "순서 편집 취소")
                    }
                    Text(
                        "$listName 정류장 순서",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = onCancel, enabled = !isSaving) { Text("취소") }
                }
                Column(
                    Modifier.padding(horizontal = 20.dp, vertical = if (compactHeader) 4.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!compactHeader) {
                        Text(
                            "자주 보는 정류장부터",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        "오른쪽 손잡이를 길게 눌러 순서를 바꾸세요.",
                        style = if (compactHeader) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StopOrderEditorNotice(
                    listName = listName,
                    modifier = Modifier.padding(horizontal = 20.dp),
                    compact = compactHeader,
                )
                Text(
                    "$listName 정류장 ${stops.size}개",
                    Modifier.padding(start = 20.dp, top = if (compactHeader) 6.dp else 18.dp, bottom = if (compactHeader) 4.dp else 8.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                StopOrderDragList(
                    stops = stops,
                    enabled = !isSaving,
                    compact = true,
                    modifier = Modifier.weight(1f),
                    onMove = onMove,
                )
            }
        }
    }
}

@Composable
private fun StopOrderEditorNotice(
    listName: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Surface(
        modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = if (compact) 6.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Default.Info,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            if (compact) {
                Text(
                    "‘$listName’ 목록만 변경 · 다른 목록은 유지 · 가까운 정류장 최대 2개 우선",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            } else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "‘$listName’ 목록에만 이 순서가 적용돼요.",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "다른 목록의 순서는 따로 유지돼요.\n가까운 정류장 최대 2개는 먼저 보여요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@Composable
internal fun StopOrderCompletionFeedback(feedbackVisible: Boolean) {
    val inspectionMode = LocalInspectionMode.current
    val feedbackVisibility = remember { MutableTransitionState(inspectionMode && feedbackVisible) }
    feedbackVisibility.targetState = feedbackVisible
    // The caller's bottom bar lifts its refresh FAB as this full-width feedback expands.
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

@Preview(name = "정류장 순서 편집", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
private fun StopOrderEditorPreview() {
    var stops by remember { mutableStateOf(stopOrderPreviewStops()) }
    TransitBoardTheme {
        StopOrderEditor(
            stops = stops,
            isSaving = false,
            errorMessage = null,
            onMove = { from, to ->
                if (from in stops.indices && to in stops.indices) {
                    stops = stops.toMutableList().apply { add(to, removeAt(from)) }
                }
            },
            onCancel = {},
            onSave = {},
        )
    }
}

@Preview(name = "정류장 순서 저장 중", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
private fun StopOrderEditorSavingPreview() {
    TransitBoardTheme {
        StopOrderEditor(
            stops = stopOrderPreviewStops(),
            isSaving = true,
            errorMessage = null,
            onMove = { _, _ -> },
            onCancel = {},
            onSave = {},
        )
    }
}

@Preview(name = "출근 목록 정류장 순서 · 3개", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
private fun CommuteListStopOrderEditorPreview() {
    val commuteStops = remember {
        stopOrderPreviewStops().filterIndexed { index, _ -> index in listOf(0, 1, 3) }
    }
    var stops by remember { mutableStateOf(commuteStops) }
    TransitBoardTheme {
        StopOrderEditor(
            stops = stops,
            isSaving = false,
            errorMessage = null,
            onMove = { from, to ->
                if (from in stops.indices && to in stops.indices) {
                    stops = stops.toMutableList().apply { add(to, removeAt(from)) }
                }
            },
            onCancel = {},
            onSave = {},
            listName = "출근",
        )
    }
}

@Preview(name = "정류장 순서 편집 · 가로 화면", showBackground = true, widthDp = 832, heightDp = 384)
@Composable
private fun StopOrderEditorLandscapePreview() {
    TransitBoardTheme {
        StopOrderEditor(
            stops = stopOrderPreviewStops(),
            isSaving = false,
            errorMessage = null,
            onMove = { _, _ -> },
            onCancel = {},
            onSave = {},
        )
    }
}

@Preview(name = "정류장 순서 저장 오류 · 큰 글씨", showBackground = true, widthDp = 384, heightDp = 832, fontScale = 1.3f)
@Composable
private fun StopOrderEditorErrorPreview() {
    TransitBoardTheme {
        StopOrderEditor(
            stops = stopOrderPreviewStops(),
            isSaving = false,
            errorMessage = "순서를 저장하지 못했어요. 다시 시도해 주세요.",
            onMove = { _, _ -> },
            onCancel = {},
            onSave = {},
        )
    }
}

@Preview(name = "정류장 순서 완료 알림 · 전체 폭", showBackground = true, widthDp = 384)
@Composable
private fun StopOrderCompletionFeedbackPreview() {
    MaterialTheme { StopOrderCompletionFeedback(feedbackVisible = true) }
}

// In-memory presentation samples only; no repository or storage access.
private fun stopOrderPreviewStops(): List<SavedStopGroup> {
    val city = TransitCity(
        displayName = "서울특별시",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )
    val samples = listOf(
        Triple("09168", "송천초등학교.미아뉴타운입구", listOf("104", "109")),
        Triple("02007", "서울역버스환승센터", listOf("151", "152")),
        Triple("02128", "시청앞", listOf("150", "172")),
        Triple("01014", "종로2가", listOf("143")),
        Triple("02152", "광화문", listOf("601", "700")),
        Triple("09012", "미아사거리역", listOf("100")),
    )
    return samples.mapIndexed { stopIndex, (id, name, routeNumbers) ->
        val stop = TransitStopRef(
            displayId = id,
            displayName = name,
            providerIds = ProviderStopIds(seoulArsId = id),
        )
        SavedStopGroup(
            stopCity = city,
            stop = stop,
            pairs = routeNumbers.mapIndexed { routeIndex, number ->
                SavedTransitRouteStopPair(
                    id = (stopIndex * 10 + routeIndex + 1).toLong(),
                    stopCity = city,
                    stop = stop,
                    routeCity = city,
                    route = TransitRouteRef(
                        routeNumber = RouteNumber(number),
                        providerIds = ProviderRouteIds(seoulBusRouteId = "preview-$number"),
                    ),
                    sortOrder = routeIndex,
                    createdAtMillis = 0L,
                    updatedAtMillis = 0L,
                )
            },
            sortOrder = stopIndex,
            identity = savedStopIdentity(city, stop),
        )
    }
}

@Composable
private fun StopOrderDragList(
    stops: List<SavedStopGroup>,
    enabled: Boolean,
    compact: Boolean,
    modifier: Modifier,
    onMove: (Int, Int) -> Unit,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val currentEnabled by rememberUpdatedState(enabled)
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
        if (!currentEnabled) return false
        val index = currentStops.indexOfFirst { it.identity.serialized == id }
        val destination = index + delta
        if (destination !in currentStops.indices) return false
        currentMove(index, destination)
        scope.launch { listState.animateScrollToItem(destination) }
        return true
    }

    fun moveDraggedItemIfNeeded(id: String) {
        if (!currentEnabled) return
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.key == id } ?: return
        val index = currentStops.indexOfFirst { it.identity.serialized == id }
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

    LaunchedEffect(enabled) {
        if (!enabled) {
            finishDrag()
            actionsId = null
        }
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
        while (draggingId == id && currentEnabled) {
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
        userScrollEnabled = enabled,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
    ) {
        itemsIndexed(stops, key = { _, stop -> stop.identity.serialized }) { index, stop ->
            val active = draggingId == stop.identity.serialized
            val settling = settlingId == stop.identity.serialized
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
                            .firstOrNull { it.key == stop.identity.serialized }?.offset?.toFloat()
                        translationY = when {
                            slotTop == null -> 0f
                            draggingId == stop.identity.serialized -> draggedTop - slotTop
                            settlingId == stop.identity.serialized -> (settleFromTop - slotTop) * (1f - settleProgress)
                            else -> 0f
                        }
                    }
                    .semantics {
                        stateDescription = "${index + 1}번째, 전체 ${stops.size}개 정류장"
                        customActions = if (enabled) {
                            buildList {
                                if (index > 0) add(CustomAccessibilityAction("위로 이동") {
                                    moveBy(stop.identity.serialized, -1)
                                })
                                if (index < stops.lastIndex) add(CustomAccessibilityAction("아래로 이동") {
                                    moveBy(stop.identity.serialized, 1)
                                })
                            }
                        } else emptyList()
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
                        Text(stop.stop.displayName ?: stop.stop.displayId, style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${stop.stopCity.displayName} · ${stop.stop.displayId} · ${stop.pairs.size}개 노선",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!compact) Text(stop.pairs.joinToString("   ") { it.route.routeNumber.value },
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Box {
                        IconButton(
                            onClick = { actionsId = stop.identity.serialized },
                            enabled = enabled,
                            modifier = Modifier.pointerInput(stop.identity.serialized, enabled) {
                                if (!enabled) return@pointerInput
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        val item = listState.layoutInfo.visibleItemsInfo
                                            .firstOrNull { it.key == stop.identity.serialized }
                                        if (item != null) {
                                            pendingMoveTarget = null
                                            settlingId = null
                                            draggedTop = item.offset.toFloat()
                                            draggedHeight = item.size.toFloat()
                                            draggingId = stop.identity.serialized
                                            actionsId = null
                                        }
                                    },
                                    onDragCancel = ::finishDrag,
                                    onDragEnd = ::finishDrag,
                                    onDrag = { change, amount ->
                                        change.consume()
                                        if (currentEnabled && draggingId == stop.identity.serialized) {
                                            draggedTop += amount.y
                                            moveDraggedItemIfNeeded(stop.identity.serialized)
                                        }
                                    },
                                )
                            },
                        ) {
                            Icon(Icons.Default.DragHandle,
                                "${stop.stop.displayName ?: stop.stop.displayId} 순서 이동. 길게 눌러 드래그하거나 눌러 이동 메뉴 열기",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        DropdownMenu(expanded = enabled && actionsId == stop.identity.serialized, onDismissRequest = { actionsId = null }) {
                            DropdownMenuItem(text = { Text("위로 이동") }, enabled = enabled && index > 0,
                                onClick = { moveBy(stop.identity.serialized, -1); actionsId = null },
                                leadingIcon = { Icon(Icons.Default.ArrowUpward, null) })
                            DropdownMenuItem(text = { Text("아래로 이동") }, enabled = enabled && index < stops.lastIndex,
                                onClick = { moveBy(stop.identity.serialized, 1); actionsId = null },
                                leadingIcon = { Icon(Icons.Default.ArrowDownward, null) })
                        }
                    }
                }
            }
        }
    }
}
