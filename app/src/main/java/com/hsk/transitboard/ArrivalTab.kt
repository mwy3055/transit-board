package com.hsk.transitboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.hsk.transitboard.data.bus.ApproachingBus
import com.hsk.transitboard.data.bus.BusArrivalBoard
import com.hsk.transitboard.data.bus.BusArrivalRepositoryException
import com.hsk.transitboard.data.bus.BusApproachPositions
import com.hsk.transitboard.data.bus.BusDataProvider
import com.hsk.transitboard.data.bus.BusRouteArrival
import com.hsk.transitboard.data.bus.BusStopDataException
import com.hsk.transitboard.data.bus.GeoCoordinate
import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderRouteIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitRouteType
import com.hsk.transitboard.data.bus.TransitStopRef
import com.hsk.transitboard.data.bus.toStopIdentityKey
import com.hsk.transitboard.data.bus.toTransitCityKey
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArrivalTabContent(
    pairs: List<SavedTransitRouteStopPair>,
    arrivalState: ArrivalBoardsUiState,
    onRefresh: () -> Unit,
    onReorderRoutes: (List<SavedTransitRouteStopPair>) -> Unit,
    onRemove: (SavedTransitRouteStopPair) -> Unit,
    modifier: Modifier = Modifier,
    currentLocation: GeoCoordinate? = null,
    locationState: ArrivalLocationUiState = ArrivalLocationUiState.Idle,
    isRefreshing: Boolean =
        arrivalState is ArrivalBoardsUiState.Loading ||
            locationState is ArrivalLocationUiState.Loading,
    autoRefreshRemainingMillis: Long = ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS,
    onLocationAction: (() -> Unit)? = null,
) {
    val locationAwareGroups = remember(pairs, currentLocation) {
        buildLocationAwareStopGroups(
            pairs = pairs,
            currentLocation = currentLocation,
        )
    }
    val stopGroups = locationAwareGroups.groups
    val canRefresh = pairs.isNotEmpty() && !isRefreshing
    val pullToRefreshState = rememberPullToRefreshState()
    val showingPreviousArrivals =
        (arrivalState as? ArrivalBoardsUiState.Loading)?.hasPreviousArrivals == true

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        state = pullToRefreshState,
        indicator = {
            // Keep the header and arrivals unobstructed during a background refresh.
            if (!isRefreshing || !showingPreviousArrivals) {
                PullToRefreshDefaults.Indicator(
                    modifier = Modifier.align(Alignment.TopCenter),
                    state = pullToRefreshState,
                    isRefreshing = isRefreshing,
                )
            }
        },
        onRefresh = {
            if (canRefresh) {
                onRefresh()
            }
        },
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = 20.dp,
                        top = 18.dp,
                        end = 20.dp,
                        bottom = 96.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ArrivalHeader(
                    stopCount = stopGroups.size,
                    routeCount = pairs.size,
                    arrivalState = arrivalState,
                    locationState = locationState,
                    onLocationAction = onLocationAction,
                )

                if (stopGroups.isEmpty()) {
                    ArrivalEmptyState()
                } else {
                    StopArrivalCardsContent(
                        stopGroups = stopGroups,
                        nearbyStops = locationAwareGroups.nearbyStops,
                        arrivalState = arrivalState,
                        onReorderRoutes = onReorderRoutes,
                        onRemove = onRemove,
                    )
                }
            }

            if (pairs.isNotEmpty()) {
                ArrivalRefreshFab(
                    remainingMillis = autoRefreshRemainingMillis,
                    isRefreshing = isRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(20.dp),
                )
            }
        }
    }
}

@Composable
private fun ArrivalHeader(
    stopCount: Int,
    routeCount: Int,
    arrivalState: ArrivalBoardsUiState,
    locationState: ArrivalLocationUiState,
    onLocationAction: (() -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "도착 정보",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (arrivalState is ArrivalBoardsUiState.Loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                }
                Text(
                    text = arrivalState.statusText(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = arrivalState.statusColor(),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        LocationStatusRow(
            locationState = locationState,
            onLocationAction = onLocationAction,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SummaryChip(text = "${stopCount}개 정류장")
            SummaryChip(text = "${routeCount}개 노선")
        }
    }
}

@Composable
internal fun LocationStatusRow(
    locationState: ArrivalLocationUiState,
    onLocationAction: (() -> Unit)?,
) {
    val statusText = locationState.statusTextOrNull() ?: return
    val actionLabel = locationState.actionLabelOrNull()

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            modifier = Modifier.weight(1f),
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color = locationState.statusColor(),
        )
        if (actionLabel != null && onLocationAction != null) {
            TextButton(onClick = onLocationAction) {
                Text(text = actionLabel)
            }
        }
    }
}

@Composable
private fun SummaryChip(text: String) {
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
internal fun ArrivalRefreshFab(
    remainingMillis: Long,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val countdown = arrivalRefreshCountdownUiState(remainingMillis)
    val refreshStateDescription = if (isRefreshing) {
        "새로고침 중"
    } else {
        "${countdown.secondsRemaining}초 후 자동 새로고침"
    }

    FloatingActionButton(
        onClick = {
            if (!isRefreshing) {
                onRefresh()
            }
        },
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = "도착 정보와 현재 위치 새로고침"
            stateDescription = refreshStateDescription
            if (isRefreshing) {
                disabled()
            }
        },
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Box(
            modifier = Modifier.size(56.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isRefreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(32.dp),
                    color = PullToRefreshDefaults.indicatorColor,
                    strokeWidth = 3.dp,
                )
            } else {
                RoundedSquareCountdownIndicator(
                    progress = countdown.progress,
                    modifier = Modifier.size(44.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.2f),
                    strokeWidth = 3.dp,
                    cornerRadius = 10.dp,
                )
                Text(
                    text = countdown.secondsRemaining.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun RoundedSquareCountdownIndicator(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color,
    trackColor: Color,
    strokeWidth: Dp,
    cornerRadius: Dp,
) {
    val pathRange = arrivalRefreshCountdownPathRange(progress)
    Canvas(modifier = modifier) {
        val strokeWidthPx = strokeWidth.toPx()
        val halfStrokeWidth = strokeWidthPx / 2f
        val left = halfStrokeWidth
        val top = halfStrokeWidth
        val right = (size.width - halfStrokeWidth).coerceAtLeast(left)
        val bottom = (size.height - halfStrokeWidth).coerceAtLeast(top)
        val radius = cornerRadius
            .toPx()
            .coerceIn(0f, minOf(right - left, bottom - top) / 2f)
        val centerX = (left + right) / 2f
        val outline = Path().apply {
            moveTo(centerX, top)
            lineTo(right - radius, top)
            quadraticTo(right, top, right, top + radius)
            lineTo(right, bottom - radius)
            quadraticTo(right, bottom, right - radius, bottom)
            lineTo(left + radius, bottom)
            quadraticTo(left, bottom, left, bottom - radius)
            lineTo(left, top + radius)
            quadraticTo(left, top, left + radius, top)
            lineTo(centerX, top)
            close()
        }
        val stroke = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)

        drawPath(
            path = outline,
            color = trackColor,
            style = stroke,
        )
        if (pathRange.endFraction > pathRange.startFraction) {
            val pathMeasure = PathMeasure().apply {
                setPath(outline, forceClosed = false)
            }
            val remainingPath = Path()
            pathMeasure.getSegment(
                startDistance = pathMeasure.length * pathRange.startFraction,
                stopDistance = pathMeasure.length * pathRange.endFraction,
                destination = remainingPath,
                startWithMoveTo = true,
            )
            drawPath(
                path = remainingPath,
                color = color,
                style = stroke,
            )
        }
    }
}

@Composable
internal fun ArrivalEmptyState() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 64.dp, bottom = 32.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                modifier = Modifier.size(34.dp),
                imageVector = Icons.Filled.DirectionsBus,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "아직 추가한 정류장과 노선이 없습니다.",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "검색/추가 탭에서 자주 보는 정류장과 노선을 추가하세요.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun StopArrivalCardsContent(
    stopGroups: List<SavedStopGroup>,
    nearbyStops: List<NearbySavedStop>,
    arrivalState: ArrivalBoardsUiState,
    onReorderRoutes: (List<SavedTransitRouteStopPair>) -> Unit,
    onRemove: ((SavedTransitRouteStopPair) -> Unit)?,
) {
    val boardsByStop = when (arrivalState) {
        is ArrivalBoardsUiState.Loading -> arrivalState.boards.associateBy {
            savedStopIdentity(city = it.city, stop = it.stop)
        }

        is ArrivalBoardsUiState.Loaded -> arrivalState.boards.associateBy {
            savedStopIdentity(city = it.city, stop = it.stop)
        }

        else -> emptyMap()
    }
    val nearbyLabelsByIdentity = nearbyStops
        .mapIndexed { index, nearbyStop ->
            nearbyStop.identity to nearbyStopLabel(
                rank = index + 1,
                distanceMeters = nearbyStop.distanceMeters,
            )
        }
        .toMap()

    var collapsedStopKeys by rememberSaveable {
        mutableStateOf(emptyList<String>())
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        stopGroups.forEach { group ->
            val expansionKey = group.expansionKey
            val expanded = expansionKey !in collapsedStopKeys
            key(group.identity.stopKey) {
                StopArrivalCard(
                    group = group,
                    nearbyLabel = nearbyLabelsByIdentity[group.identity],
                    board = boardsByStop[group.identity],
                    expanded = expanded,
                    showMissingArrivals = arrivalState is ArrivalBoardsUiState.Loaded,
                    onExpandedChange = { nextExpanded ->
                        collapsedStopKeys = if (nextExpanded) {
                            collapsedStopKeys - expansionKey
                        } else {
                            (collapsedStopKeys + expansionKey).distinct()
                        }
                    },
                    onReorderRoutes = onReorderRoutes,
                    onRemove = onRemove,
                )
            }
        }
    }
}

@Composable
private fun StopArrivalCard(
    group: SavedStopGroup,
    nearbyLabel: String?,
    board: BusArrivalBoard?,
    expanded: Boolean,
    showMissingArrivals: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onReorderRoutes: (List<SavedTransitRouteStopPair>) -> Unit,
    onRemove: ((SavedTransitRouteStopPair) -> Unit)?,
) {
    val cardModifier = if (nearbyLabel == null) {
        Modifier.fillMaxWidth()
    } else {
        Modifier
            .fillMaxWidth()
            .semantics {
                stateDescription = nearbyLabel
            }
    }
    ElevatedCard(
        modifier = cardModifier,
        shape = RoundedCornerShape(8.dp),
        colors = if (nearbyLabel == null) {
            CardDefaults.elevatedCardColors()
        } else {
            CardDefaults.elevatedCardColors(containerColor = NearbyStopContainerColor)
        },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            StopArrivalCardHeader(
                group = group,
                nearbyLabel = nearbyLabel,
                expanded = expanded,
                onExpandedChange = onExpandedChange,
            )

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(
                    animationSpec = tween(durationMillis = 220),
                    expandFrom = Alignment.Top,
                ) + fadeIn(
                    animationSpec = tween(durationMillis = 140, delayMillis = 40),
                ),
                exit = shrinkVertically(
                    animationSpec = tween(durationMillis = 180),
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(
                    animationSpec = tween(durationMillis = 100),
                ),
            ) {
                ReorderableRouteArrivalRows(
                    group = group,
                    board = board,
                    showMissingArrivals = showMissingArrivals,
                    onReorderRoutes = onReorderRoutes,
                    onRemove = onRemove,
                )
            }
        }
    }
}

@Composable
private fun StopArrivalCardHeader(
    group: SavedStopGroup,
    nearbyLabel: String?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (nearbyLabel != null) {
                NearbyStopBadge(label = nearbyLabel)
            }
            Text(
                text = group.stop.displayName ?: group.stop.displayId,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${group.stopCity.displayName} · ${group.stop.displayId} · ${group.pairs.size}개 노선",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        IconButton(onClick = { onExpandedChange(!expanded) }) {
            Icon(
                imageVector = if (expanded) {
                    Icons.Filled.ExpandLess
                } else {
                    Icons.Filled.ExpandMore
                },
                contentDescription = if (expanded) {
                    "정류장 접기"
                } else {
                    "정류장 펼치기"
                },
            )
        }
    }
}

@Composable
private fun NearbyStopBadge(label: String) {
    Surface(
        color = NearbyStopAccentColor.copy(alpha = 0.12f),
        contentColor = NearbyStopAccentColor,
        shape = RoundedCornerShape(999.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                modifier = Modifier.size(15.dp),
                imageVector = Icons.Filled.LocationOn,
                contentDescription = null,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ReorderableRouteArrivalRows(
    group: SavedStopGroup,
    board: BusArrivalBoard?,
    showMissingArrivals: Boolean,
    onReorderRoutes: (List<SavedTransitRouteStopPair>) -> Unit,
    onRemove: ((SavedTransitRouteStopPair) -> Unit)?,
) {
    var orderedPairs by remember(group.pairs) {
        mutableStateOf(group.pairs)
    }
    var draggingPairId by remember {
        mutableStateOf<Long?>(null)
    }
    var draggedOffsetY by remember {
        mutableStateOf(0f)
    }
    var itemHeights by remember {
        mutableStateOf(emptyMap<Long, Int>())
    }
    var itemTopOffsets by remember {
        mutableStateOf(emptyMap<Long, Float>())
    }
    val density = LocalDensity.current
    val fallbackItemHeightPx = with(density) { 72.dp.toPx() }

    fun currentDragTargetIndex(pairId: Long): Int =
        calculateRouteDragTargetIndex(
            orderedIds = orderedPairs.map { it.id },
            draggedId = pairId,
            dragOffsetY = draggedOffsetY,
            itemTopOffsets = itemTopOffsets,
            itemHeights = itemHeights,
            fallbackItemHeightPx = fallbackItemHeightPx,
        )

    fun finishDrag(saveOrder: Boolean) {
        val pairId = draggingPairId
        val fromIndex = orderedPairs.indexOfFirst { it.id == pairId }
        val toIndex = pairId
            ?.let(::currentDragTargetIndex)
            ?.coerceIn(orderedPairs.indices)
        if (saveOrder && fromIndex != -1 && toIndex != null && fromIndex != toIndex) {
            val reorderedPairs = orderedPairs.moveItem(fromIndex, toIndex)
            orderedPairs = reorderedPairs
            onReorderRoutes(reorderedPairs)
        }
        draggingPairId = null
        draggedOffsetY = 0f
    }

    fun itemHeight(pairId: Long): Float =
        itemHeights[pairId]?.toFloat() ?: fallbackItemHeightPx

    fun normalizedItemTopOffsets(): Map<Long, Float> =
        normalizeRouteDragTopOffsets(
            orderedIds = orderedPairs.map { it.id },
            itemTopOffsets = itemTopOffsets,
        )

    fun clampDragOffset(
        pairId: Long,
        offsetY: Float,
    ): Float {
        val topOffsets = normalizedItemTopOffsets()
        val currentTop = topOffsets[pairId] ?: return offsetY
        val firstTop = topOffsets.values.minOrNull() ?: return offsetY
        val lastBottom = orderedPairs.maxOfOrNull { pair ->
            (topOffsets[pair.id] ?: return@maxOfOrNull Float.MIN_VALUE) + itemHeight(pair.id)
        } ?: return offsetY
        if (lastBottom == Float.MIN_VALUE) {
            return offsetY
        }

        val minOffset = firstTop - currentTop
        val maxOffset = lastBottom - currentTop - itemHeight(pairId)
        return offsetY.coerceIn(
            minimumValue = minOffset,
            maximumValue = maxOffset,
        )
    }

    fun previewOffsetY(
        index: Int,
        pair: SavedTransitRouteStopPair,
    ): Int {
        val activePairId = draggingPairId ?: return 0
        if (pair.id == activePairId) {
            return draggedOffsetY.roundToInt()
        }

        val fromIndex = orderedPairs.indexOfFirst { it.id == activePairId }
        val toIndex = currentDragTargetIndex(activePairId)
        if (fromIndex == -1 || fromIndex == toIndex) {
            return 0
        }

        val destinationIndex = when {
            fromIndex < toIndex && index in (fromIndex + 1)..toIndex -> index - 1
            fromIndex > toIndex && index in toIndex until fromIndex -> index + 1
            else -> index
        }
        if (destinationIndex == index || destinationIndex !in orderedPairs.indices) {
            return 0
        }

        val topOffsets = normalizedItemTopOffsets()
        val currentTop = topOffsets[pair.id] ?: return 0
        val destinationTop = topOffsets[orderedPairs[destinationIndex].id] ?: return 0
        return (destinationTop - currentTop).roundToInt()
    }

    Column(
        modifier = Modifier.padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        orderedPairs.forEachIndexed { index, pair ->
            if (index > 0) {
                HorizontalDivider()
            }

            key(pair.id) {
                val isDragging = draggingPairId == pair.id
                RouteArrivalRow(
                    modifier = Modifier
                        .zIndex(if (isDragging) 1f else 0f)
                        .onGloballyPositioned { coordinates ->
                            if (draggingPairId == null) {
                                itemHeights = itemHeights + (pair.id to coordinates.size.height)
                                itemTopOffsets = itemTopOffsets + (pair.id to coordinates.positionInParent().y)
                            }
                        }
                        .offset {
                            IntOffset(
                                x = 0,
                                y = previewOffsetY(index = index, pair = pair),
                            )
                        }
                        .pointerInput(pair.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    val topOffsets = normalizedItemTopOffsets()
                                    itemTopOffsets = topOffsets
                                    draggingPairId = pair.id
                                    draggedOffsetY = 0f
                                },
                                onDragEnd = { finishDrag(saveOrder = true) },
                                onDragCancel = { finishDrag(saveOrder = false) },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    if (draggingPairId == pair.id) {
                                        draggedOffsetY = clampDragOffset(
                                            pairId = pair.id,
                                            offsetY = draggedOffsetY + dragAmount.y,
                                        )
                                    }
                                },
                            )
                        },
                    pair = pair,
                    arrival = board?.arrivals?.firstOrNull { it.route == pair.route },
                    showMissingArrival = showMissingArrivals,
                    isDragging = isDragging,
                    onRemove = onRemove?.let { remove -> { remove(pair) } },
                )
            }
        }
    }
}

@Composable
private fun RouteArrivalRow(
    modifier: Modifier = Modifier,
    pair: SavedTransitRouteStopPair,
    arrival: BusRouteArrival?,
    showMissingArrival: Boolean,
    isDragging: Boolean = false,
    onRemove: (() -> Unit)?,
) {
    val loadedArrival = arrival as? BusRouteArrival.Loaded
    val failedArrival = arrival as? BusRouteArrival.Failed
    val firstBus = loadedArrival?.positions?.vehicles?.firstOrNull()
    val secondBus = loadedArrival?.positions?.vehicles?.drop(1)?.firstOrNull()
    val routeNumber = routeDisplayNumber(pair.route.routeNumber.value)
    val routeBadgeColors = resolveRouteBadgeColors(
        route = pair.route,
        arrival = arrival,
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = if (isDragging) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    Color.Transparent
                },
                shape = RoundedCornerShape(8.dp),
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RouteBadge(
            routeNumber = routeNumber,
            colors = routeBadgeColors,
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            SeatBadgeRow {
                Text(
                    text = routePrimaryText(
                        firstBus = firstBus,
                        failedArrival = failedArrival,
                        showMissingArrival = showMissingArrival || loadedArrival != null,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (failedArrival == null) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (firstBus?.viaTurnaround == true) {
                    TurnaroundPill()
                }
                firstBus?.remainingSeats?.let { SeatBadge(it) }
            }

            secondBus?.let { bus ->
                SeatBadgeRow {
                    Text(
                        text = "다음 ${bus.secondaryMessage()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    bus.remainingSeats?.let { SeatBadge(it) }
                }
            }

            failedArrival?.let { failed ->
                ErrorLine(text = failed.throwable.toDisplayMessage())
            }

            if (firstBus != null) {
                Text(
                    text = firstBus.currentLocationMessage(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Icon(
            modifier = Modifier.size(20.dp),
            imageVector = Icons.Filled.DragIndicator,
            contentDescription = null,
            tint = if (isDragging) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )

        if (onRemove != null) {
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "${routeNumber}번 삭제",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RouteBadge(
    routeNumber: String,
    colors: RouteBadgeColors,
) {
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
            Text(
                text = routeNumber,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TurnaroundPill() {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            text = "회차 전",
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}

@Composable
private fun ErrorLine(text: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            modifier = Modifier.size(14.dp),
            imageVector = Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun routePrimaryText(
    firstBus: ApproachingBus?,
    failedArrival: BusRouteArrival.Failed?,
    showMissingArrival: Boolean,
): String =
    when {
        firstBus != null -> firstBus.primaryMessage()
        failedArrival != null -> "도착 정보 오류"
        showMissingArrival -> "도착 정보 없음"
        else -> "대기 중"
    }

private fun ApproachingBus.primaryMessage(): String =
    when {
        viaTurnaround -> "${stopsAway}정류장 후 도착"
        arrivalMessage != null -> arrivalMessage
        remainingSeats == null -> "도착 메시지 없음"
        stopsAway == 0 -> "곧 도착"
        else -> "${stopsAway}정류장 후"
    }

private fun ApproachingBus.secondaryMessage(): String =
    estimatedArrivalSeconds?.formatArrivalDelay()
        ?: arrivalMessage
        ?: "${stopsAway}정류장 후"

private fun ApproachingBus.currentLocationMessage(): String =
    currentStopName?.let { "${it} 전" } ?: "현재 위치 정보 없음"

private fun Int.formatArrivalDelay(): String {
    val minutes = this / 60
    val seconds = this % 60
    return when {
        minutes > 0 -> "${minutes}분 후"
        seconds > 0 -> "${seconds}초 후"
        else -> "곧 도착"
    }
}

internal data class RouteBadgeColors(
    val container: Color,
    val content: Color,
)

internal fun resolveRouteBadgeColors(
    route: TransitRouteRef,
    arrival: BusRouteArrival? = null,
): RouteBadgeColors {
    val routeNumber = route.routeNumber.value.trim()
    val routeType = route.resolvedRouteType(arrival)
    val provider = routeType?.provider ?: route.inferredProvider()

    return when {
        provider == BusDataProvider.SEOUL && routeNumber.startsWith("N", ignoreCase = true) ->
            RouteBadgePalette.Night

        provider == BusDataProvider.SEOUL ->
            seoulRouteBadgeColors(routeType?.code ?: inferSeoulRouteTypeCode(routeNumber))

        provider == BusDataProvider.GBIS || provider == BusDataProvider.TAGO ->
            genericRouteBadgeColors(routeType)

        else -> RouteBadgePalette.Unknown
    }
}

internal fun routeTypeDisplayLabel(
    route: TransitRouteRef,
    arrival: BusRouteArrival? = null,
): String? {
    val routeNumber = route.routeNumber.value.trim()
    val routeType = route.resolvedRouteType(arrival)
    val provider = routeType?.provider ?: route.inferredProvider()

    return when {
        provider == BusDataProvider.SEOUL ->
            seoulRouteTypeLabel(routeType?.code ?: inferSeoulRouteTypeCode(routeNumber), routeNumber)

        provider == BusDataProvider.GBIS || provider == BusDataProvider.TAGO ->
            genericRouteTypeLabel(routeType)

        else -> null
    }
}

private fun TransitRouteRef.resolvedRouteType(arrival: BusRouteArrival?): TransitRouteType? =
    routeType ?: arrival.toRouteType()

private fun BusRouteArrival?.toRouteType(): TransitRouteType? {
    val loaded = this as? BusRouteArrival.Loaded ?: return null
    val routeTypeCode = loaded.positions.vehicles
        .firstNotNullOfOrNull { bus -> bus.routeType?.takeIf(String::isNotBlank) }
        ?: return null
    return TransitRouteType(
        provider = loaded.positions.provider,
        code = routeTypeCode,
    )
}

private fun TransitRouteRef.inferredProvider(): BusDataProvider? =
    when {
        providerIds.seoulBusRouteId?.isNotBlank() == true -> BusDataProvider.SEOUL
        providerIds.tagoRouteId?.isNotBlank() == true -> BusDataProvider.TAGO
        providerIds.gbisRouteId?.isNotBlank() == true -> BusDataProvider.GBIS
        else -> null
    }

private fun seoulRouteBadgeColors(routeTypeCode: String?): RouteBadgeColors =
    when (routeTypeCode?.trim()) {
        "1" -> RouteBadgePalette.Airport
        "2" -> RouteBadgePalette.Green
        "3" -> RouteBadgePalette.Blue
        "4" -> RouteBadgePalette.Green
        "5" -> RouteBadgePalette.Yellow
        "6" -> RouteBadgePalette.Red
        "7", "8" -> RouteBadgePalette.Unknown
        else -> RouteBadgePalette.Unknown
    }

private fun seoulRouteTypeLabel(
    routeTypeCode: String?,
    routeNumber: String,
): String? =
    when {
        routeNumber.startsWith("N", ignoreCase = true) -> "\uC2EC\uC57C"
        routeTypeCode?.trim() == "1" -> "\uACF5\uD56D"
        routeTypeCode?.trim() == "2" -> "\uB9C8\uC744"
        routeTypeCode?.trim() == "3" -> "\uAC04\uC120"
        routeTypeCode?.trim() == "4" -> "\uC9C0\uC120"
        routeTypeCode?.trim() == "5" -> "\uC21C\uD658"
        routeTypeCode?.trim() == "6" -> "\uAD11\uC5ED"
        routeTypeCode?.trim() == "7" -> "\uC778\uCC9C"
        routeTypeCode?.trim() == "8" -> "\uACBD\uAE30"
        else -> null
    }

private fun inferSeoulRouteTypeCode(routeNumber: String): String? {
    val normalized = routeNumber.trim().uppercase()
    if (normalized.startsWith("N")) {
        return SEOUL_NIGHT_ROUTE_TYPE
    }
    if (!normalized.all(Char::isDigit)) {
        return null
    }

    return when {
        isLikelySeoulAirportRouteNumber(normalized) -> SEOUL_AIRPORT_ROUTE_TYPE
        normalized.length == 4 && normalized.startsWith("9") -> SEOUL_METRO_ROUTE_TYPE
        normalized.length == 4 -> SEOUL_BRANCH_ROUTE_TYPE
        normalized.length in 1..3 -> SEOUL_TRUNK_ROUTE_TYPE
        else -> null
    }
}

private fun isLikelySeoulAirportRouteNumber(normalizedRouteNumber: String): Boolean =
    normalizedRouteNumber.length == 4 &&
        normalizedRouteNumber.all(Char::isDigit) &&
        normalizedRouteNumber.startsWith("610")

private fun genericRouteBadgeColors(routeType: TransitRouteType?): RouteBadgeColors =
    when (genericRouteTypeLabel(routeType)) {
        "\uACF5\uD56D" -> RouteBadgePalette.Airport
        "\uC21C\uD658" -> RouteBadgePalette.Yellow
        "\uAD11\uC5ED", "\uAD11\uC5ED\uAE09\uD589", "\uC9C1\uD589\uC88C\uC11D", "\uC88C\uC11D" ->
            RouteBadgePalette.Red
        "\uAC04\uC120" -> RouteBadgePalette.Blue
        "\uC9C0\uC120", "\uB9C8\uC744", "\uC77C\uBC18" -> RouteBadgePalette.Green
        else -> RouteBadgePalette.Unknown
    }

private fun genericRouteTypeLabel(routeType: TransitRouteType?): String? {
    val code = routeType?.code?.trim()
    val text = listOfNotNull(routeType?.name, routeType?.code)
        .joinToString(" ")

    return when {
        routeType?.provider == BusDataProvider.GBIS && code != null ->
            gbisRouteTypeLabel(code) ?: routeTypeLabelFromText(text)
        else -> routeTypeLabelFromText(text)
    }
}

private fun gbisRouteTypeLabel(code: String): String? =
    when (code) {
        "11", "21" -> "\uC9C1\uD589\uC88C\uC11D"
        "12", "22", "42", "52" -> "\uC88C\uC11D"
        "13", "15", "23", "43", "53" -> "\uC77C\uBC18"
        "14" -> "\uAD11\uC5ED\uAE09\uD589"
        "16" -> "\uC21C\uD658"
        "30" -> "\uB9C8\uC744"
        "51" -> "\uACF5\uD56D"
        else -> null
    }

private fun routeTypeLabelFromText(text: String): String? =
    when {
        text.contains("\uACF5\uD56D") -> "\uACF5\uD56D"
        text.contains("\uAD11\uC5ED\uAE09\uD589") -> "\uAD11\uC5ED\uAE09\uD589"
        text.contains("\uC9C1\uD589\uC88C\uC11D") -> "\uC9C1\uD589\uC88C\uC11D"
        text.contains("\uC88C\uC11D") || text.contains("\uAE09\uD589") -> "\uC88C\uC11D"
        text.contains("\uAD11\uC5ED") -> "\uAD11\uC5ED"
        text.contains("\uC21C\uD658") -> "\uC21C\uD658"
        text.contains("\uAC04\uC120") -> "\uAC04\uC120"
        text.contains("\uC9C0\uC120") -> "\uC9C0\uC120"
        text.contains("\uB9C8\uC744") -> "\uB9C8\uC744"
        text.contains("\uC77C\uBC18") || text.contains("\uC2DC\uB0B4") -> "\uC77C\uBC18"
        else -> null
    }

private object RouteBadgePalette {
    val Airport = RouteBadgeColors(container = Color(0xFF00838F), content = Color.White)
    val Blue = RouteBadgeColors(container = Color(0xFF1E5AA8), content = Color.White)
    val Green = RouteBadgeColors(container = Color(0xFF2E7D32), content = Color.White)
    val Yellow = RouteBadgeColors(container = Color(0xFFF9A825), content = Color(0xFF212121))
    val Red = RouteBadgeColors(container = Color(0xFFC62828), content = Color.White)
    val Night = RouteBadgeColors(container = Color(0xFF1B2A57), content = Color.White)
    val Incheon = RouteBadgeColors(container = Color(0xFF1565C0), content = Color.White)
    val Gyeonggi = RouteBadgeColors(container = Color(0xFFB71C1C), content = Color.White)
    val Unknown = RouteBadgeColors(container = Color(0xFF6B7280), content = Color.White)
}

private const val SEOUL_NIGHT_ROUTE_TYPE = "N"
private const val SEOUL_AIRPORT_ROUTE_TYPE = "1"
private const val SEOUL_TRUNK_ROUTE_TYPE = "3"
private const val SEOUL_BRANCH_ROUTE_TYPE = "4"
private const val SEOUL_METRO_ROUTE_TYPE = "6"

sealed interface ArrivalBoardsUiState {
    data object Idle : ArrivalBoardsUiState
    data class Loading(
        val boards: List<BusArrivalBoard> = emptyList(),
        val hasPreviousArrivals: Boolean = false,
    ) : ArrivalBoardsUiState
    data class Loaded(val boards: List<BusArrivalBoard>) : ArrivalBoardsUiState
    data class Failed(val throwable: Throwable) : ArrivalBoardsUiState
}

sealed interface ArrivalLocationUiState {
    data object Idle : ArrivalLocationUiState
    data object Loading : ArrivalLocationUiState
    data object Current : ArrivalLocationUiState
    data object LastKnown : ArrivalLocationUiState
    data object PermissionRequired : ArrivalLocationUiState
    data object PrecisePermissionRequired : ArrivalLocationUiState
    data object LocationDisabled : ArrivalLocationUiState
    data object StopCoordinatesIncomplete : ArrivalLocationUiState
    data class Failed(
        val message: String = "현재 위치를 가져오지 못했습니다.",
    ) : ArrivalLocationUiState
}

@Composable
private fun ArrivalBoardsUiState.statusColor(): Color =
    when (this) {
        is ArrivalBoardsUiState.Failed -> MaterialTheme.colorScheme.error
        is ArrivalBoardsUiState.Loading -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

internal fun ArrivalBoardsUiState.statusText(): String =
    when (this) {
        ArrivalBoardsUiState.Idle -> "저장된 정류장을 추가하면 도착 정보를 볼 수 있습니다."
        is ArrivalBoardsUiState.Loading ->
            if (hasPreviousArrivals) "갱신 중" else "불러오는 중..."
        is ArrivalBoardsUiState.Failed -> "오류: ${throwable.toDisplayMessage()}"
        is ArrivalBoardsUiState.Loaded -> "방금 갱신"
    }

@Composable
private fun ArrivalLocationUiState.statusColor(): Color =
    when (this) {
        is ArrivalLocationUiState.Failed -> MaterialTheme.colorScheme.error
        ArrivalLocationUiState.Loading -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

internal fun ArrivalLocationUiState.statusTextOrNull(): String? =
    when (this) {
        ArrivalLocationUiState.Idle -> null
        ArrivalLocationUiState.Loading -> "현재 위치 확인 중..."
        ArrivalLocationUiState.Current -> "현재 위치 기준으로 가까운 정류장을 표시합니다."
        ArrivalLocationUiState.LastKnown ->
            "현재 위치를 가져오지 못해 마지막 위치 기준으로 표시합니다."
        ArrivalLocationUiState.PermissionRequired ->
            "가까운 정류장을 표시하려면 위치 권한이 필요합니다."
        ArrivalLocationUiState.PrecisePermissionRequired ->
            "가까운 정류장을 표시하려면 정확한 위치를 허용해 주세요."
        ArrivalLocationUiState.LocationDisabled ->
            "가까운 정류장을 표시하려면 기기의 위치를 켜 주세요."
        ArrivalLocationUiState.StopCoordinatesIncomplete ->
            "일부 정류장의 위치를 확인하지 못했습니다."
        is ArrivalLocationUiState.Failed -> message
    }

internal fun ArrivalLocationUiState.actionLabelOrNull(): String? =
    when (this) {
        ArrivalLocationUiState.PermissionRequired -> "위치 권한 허용"
        ArrivalLocationUiState.PrecisePermissionRequired -> "정확한 위치 허용"
        ArrivalLocationUiState.LocationDisabled -> "위치 설정"
        ArrivalLocationUiState.StopCoordinatesIncomplete,
        is ArrivalLocationUiState.Failed,
        -> "다시 시도"
        else -> null
    }

fun Throwable.toDisplayMessage(): String =
    when (this) {
        is BusArrivalRepositoryException -> when (val currentReason = reason) {
            is BusArrivalRepositoryException.Reason.MissingDataStore ->
                "${currentReason.provider} API 키가 설정되지 않았습니다."

            is BusArrivalRepositoryException.Reason.UnsupportedStop ->
                "지원할 수 있는 provider ID가 없는 정류장입니다. (${currentReason.stop.displayId})"
        }

        is BusStopDataException -> when (val currentReason = reason) {
            is BusStopDataException.Reason.Network ->
                if (currentReason.provider == BusDataProvider.SEOUL) {
                    "서울 버스 서버에 연결하지 못했습니다. 네트워크 상태를 확인해 주세요."
                } else {
                    message ?: "서버에 연결하지 못했습니다."
                }

            is BusStopDataException.Reason.ApiRejected ->
                if (
                    currentReason.provider == BusDataProvider.SEOUL &&
                    currentReason.code == SEOUL_AUTH_FAILURE_CODE
                ) {
                    "서울 버스 API 인증에 실패했습니다. 등록한 API 키와 서비스 이용 권한을 확인하세요."
                } else {
                    "${currentReason.provider} API 오류 ${currentReason.code}: ${currentReason.providerMessage}"
                }

            else -> message ?: currentReason.toString()
        }

        else -> message ?: javaClass.simpleName
    }

internal data class SavedStopIdentity(
    val stopKey: String,
) {
    val serialized: String
        get() = stopKey
}

internal data class SavedStopGroup(
    val stopCity: TransitCity,
    val stop: TransitStopRef,
    val pairs: List<SavedTransitRouteStopPair>,
    val sortOrder: Int,
    val identity: SavedStopIdentity,
)

internal data class NearbySavedStop(
    val identity: SavedStopIdentity,
    val distanceMeters: Double,
)

internal data class LocationAwareStopGroups(
    val groups: List<SavedStopGroup>,
    val nearbyStops: List<NearbySavedStop>,
)

internal data class ArrivalRefreshCountdownUiState(
    val secondsRemaining: Int,
    val progress: Float,
)

internal data class ArrivalRefreshCountdownPathRange(
    val startFraction: Float,
    val endFraction: Float,
)

internal fun arrivalRefreshCountdownPathRange(
    progress: Float,
): ArrivalRefreshCountdownPathRange {
    val boundedProgress = progress.coerceIn(0f, 1f)
    return ArrivalRefreshCountdownPathRange(
        startFraction = 1f - boundedProgress,
        endFraction = 1f,
    )
}

internal fun arrivalRefreshCountdownUiState(
    remainingMillis: Long,
    intervalMillis: Long = ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS,
): ArrivalRefreshCountdownUiState {
    require(intervalMillis > 0L) { "intervalMillis must be positive." }
    val boundedRemainingMillis = remainingMillis.coerceIn(0L, intervalMillis)
    val wholeSeconds = boundedRemainingMillis / MILLIS_PER_SECOND
    val hasPartialSecond = boundedRemainingMillis % MILLIS_PER_SECOND != 0L
    return ArrivalRefreshCountdownUiState(
        secondsRemaining = (wholeSeconds + if (hasPartialSecond) 1L else 0L).toInt(),
        progress = boundedRemainingMillis.toFloat() / intervalMillis.toFloat(),
    )
}

internal fun shouldRequestArrivalAutoRefresh(
    hasSavedPairs: Boolean,
    isRefreshing: Boolean,
    remainingMillis: Long,
): Boolean =
    hasSavedPairs &&
        !isRefreshing &&
        remainingMillis <= 0L

private val SavedStopGroup.expansionKey: String
    get() = identity.serialized

internal fun List<SavedTransitRouteStopPair>.toSavedStopGroups(): List<SavedStopGroup> =
    groupBy { pair -> savedStopIdentity(city = pair.stopCity, stop = pair.stop) }
        .map { (identity, pairs) ->
            val sortedPairs = pairs.sortedWith(
                compareBy<SavedTransitRouteStopPair> { it.sortOrder }
                    .thenBy { it.id },
            )
            SavedStopGroup(
                stopCity = sortedPairs.first().stopCity,
                stop = sortedPairs.first().stop,
                pairs = sortedPairs,
                sortOrder = sortedPairs.first().sortOrder,
                identity = identity,
            )
        }
        .sortedWith(
            compareBy<SavedStopGroup> { it.sortOrder }
                .thenBy { it.stop.displayId },
        )

internal fun buildLocationAwareStopGroups(
    pairs: List<SavedTransitRouteStopPair>,
    currentLocation: GeoCoordinate?,
    maxDistanceMeters: Double = NEARBY_STOP_MAX_DISTANCE_METERS,
    maxNearbyStopCount: Int = NEARBY_STOP_MAX_COUNT,
    stopOrder: List<String> = emptyList(),
): LocationAwareStopGroups {
    require(maxDistanceMeters >= 0.0) { "maxDistanceMeters must not be negative." }
    require(maxNearbyStopCount >= 0) { "maxNearbyStopCount must not be negative." }

    val groups = stopGroupsInOrder(pairs.toSavedStopGroups(), stopOrder)
    if (groups.isEmpty() || currentLocation == null) {
        return LocationAwareStopGroups(groups = groups, nearbyStops = emptyList())
    }

    val locatedGroups = groups.map { group ->
        group to group.pairs.firstNotNullOfOrNull { it.stopLocation }
    }
    if (locatedGroups.any { (_, location) -> location == null }) {
        return LocationAwareStopGroups(groups = groups, nearbyStops = emptyList())
    }

    val persistedIndexByIdentity = groups
        .mapIndexed { index, group -> group.identity to index }
        .toMap()
    val nearbyStops = locatedGroups
        .map { (group, location) ->
            NearbySavedStop(
                identity = group.identity,
                distanceMeters = haversineDistanceMeters(
                    first = currentLocation,
                    second = checkNotNull(location),
                ),
            )
        }
        .filter {
            it.distanceMeters <= maxDistanceMeters + DISTANCE_COMPARISON_EPSILON_METERS
        }
        .sortedWith(
            compareBy<NearbySavedStop> { it.distanceMeters }
                .thenBy { persistedIndexByIdentity.getValue(it.identity) },
        )
        .take(maxNearbyStopCount)
    if (nearbyStops.isEmpty()) {
        return LocationAwareStopGroups(groups = groups, nearbyStops = emptyList())
    }

    val groupsByIdentity = groups.associateBy { it.identity }
    val nearbyIdentities = nearbyStops.mapTo(mutableSetOf()) { it.identity }
    val promotedGroups = buildList(groups.size) {
        nearbyStops.forEach { nearbyStop ->
            add(groupsByIdentity.getValue(nearbyStop.identity))
        }
        groups.forEach { group ->
            if (group.identity !in nearbyIdentities) {
                add(group)
            }
        }
    }
    return LocationAwareStopGroups(
        groups = promotedGroups,
        nearbyStops = nearbyStops,
    )
}

internal fun savedStopIdentity(
    city: TransitCity,
    stop: TransitStopRef,
): SavedStopIdentity = SavedStopIdentity(
    stopKey = stop.toStopIdentityKey(city.toTransitCityKey()),
)

internal fun haversineDistanceMeters(
    first: GeoCoordinate,
    second: GeoCoordinate,
): Double {
    val firstLatitude = Math.toRadians(first.latitude)
    val secondLatitude = Math.toRadians(second.latitude)
    val latitudeDelta = secondLatitude - firstLatitude
    val longitudeDelta = Math.toRadians(second.longitude - first.longitude)
    val haversine =
        sin(latitudeDelta / 2.0) * sin(latitudeDelta / 2.0) +
            cos(firstLatitude) * cos(secondLatitude) *
            sin(longitudeDelta / 2.0) * sin(longitudeDelta / 2.0)
    val centralAngle = 2.0 * atan2(
        sqrt(haversine.coerceIn(0.0, 1.0)),
        sqrt((1.0 - haversine).coerceIn(0.0, 1.0)),
    )
    return EARTH_RADIUS_METERS * centralAngle
}

internal fun nearbyStopLabel(
    rank: Int,
    distanceMeters: Double,
): String {
    require(rank >= 1) { "rank must be at least 1." }
    val proximityLabel = when (rank) {
        1 -> "가장 가까움"
        2 -> "두 번째로 가까움"
        else -> "${rank}번째로 가까움"
    }
    return "$proximityLabel · 약 ${distanceMeters.coerceAtLeast(0.0).roundToInt()} m"
}

private fun List<SavedTransitRouteStopPair>.moveItem(
    fromIndex: Int,
    toIndex: Int,
): List<SavedTransitRouteStopPair> {
    if (fromIndex == toIndex || fromIndex !in indices || toIndex !in indices) {
        return this
    }

    return toMutableList().apply {
        add(toIndex, removeAt(fromIndex))
    }
}

internal fun calculateRouteDragTargetIndex(
    orderedIds: List<Long>,
    draggedId: Long,
    dragOffsetY: Float,
    itemTopOffsets: Map<Long, Float>,
    itemHeights: Map<Long, Int>,
    fallbackItemHeightPx: Float,
): Int {
    if (orderedIds.isEmpty()) {
        return 0
    }
    val fromIndex = orderedIds.indexOf(draggedId)
    if (fromIndex == -1) {
        return 0
    }
    if (dragOffsetY == 0f) {
        return fromIndex
    }

    val normalizedTopOffsets = normalizeRouteDragTopOffsets(
        orderedIds = orderedIds,
        itemTopOffsets = itemTopOffsets,
    )
    val draggedTop = normalizedTopOffsets[draggedId] ?: return fromIndex
    val draggedHeight = itemHeights[draggedId]?.toFloat() ?: fallbackItemHeightPx

    return if (dragOffsetY > 0f) {
        val draggedBottom = draggedTop + dragOffsetY + draggedHeight
        var targetIndex = fromIndex
        for (index in (fromIndex + 1)..orderedIds.lastIndex) {
            val itemId = orderedIds[index]
            val itemTop = normalizedTopOffsets[itemId] ?: break
            val itemHeight = itemHeights[itemId]?.toFloat() ?: fallbackItemHeightPx
            val itemHalfY = itemTop + itemHeight / 2f
            if (draggedBottom >= itemHalfY) {
                targetIndex = index
            } else {
                break
            }
        }
        targetIndex
    } else {
        val draggedTopAfterOffset = draggedTop + dragOffsetY
        var targetIndex = fromIndex
        for (index in (fromIndex - 1) downTo 0) {
            val itemId = orderedIds[index]
            val itemTop = normalizedTopOffsets[itemId] ?: break
            val itemHeight = itemHeights[itemId]?.toFloat() ?: fallbackItemHeightPx
            val itemHalfY = itemTop + itemHeight / 2f
            if (draggedTopAfterOffset <= itemHalfY) {
                targetIndex = index
            } else {
                break
            }
        }
        targetIndex
    }
}

internal fun normalizeRouteDragTopOffsets(
    orderedIds: List<Long>,
    itemTopOffsets: Map<Long, Float>,
): Map<Long, Float> {
    if (orderedIds.isEmpty()) {
        return emptyMap()
    }

    val measuredTopOffsets = orderedIds.mapNotNull { itemTopOffsets[it] }
    if (measuredTopOffsets.size != orderedIds.size) {
        return itemTopOffsets
    }

    val sortedTopOffsets = measuredTopOffsets.sorted()
    return orderedIds
        .mapIndexed { index, id -> id to sortedTopOffsets[index] }
        .toMap()
}

private val NearbyStopContainerColor = Color(0xFFE3F2FD)
private val NearbyStopAccentColor = Color(0xFF1565C0)

private const val EARTH_RADIUS_METERS = 6_371_000.0
private const val DISTANCE_COMPARISON_EPSILON_METERS = 1e-6
private const val MILLIS_PER_SECOND = 1_000L
internal const val NEARBY_STOP_MAX_DISTANCE_METERS = 1_000.0
internal const val NEARBY_STOP_MAX_COUNT = 2
internal const val ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS = 15_000L
internal const val ARRIVAL_AUTO_REFRESH_TIMER_TICK_MILLIS = 100L
private const val SEOUL_AUTH_FAILURE_CODE = "7"

@Preview(showBackground = true)
@Composable
private fun ArrivalTabContentPreview() {
    TransitBoardTheme {
        ArrivalTabContent(
            pairs = PreviewSavedPairs,
            arrivalState = ArrivalBoardsUiState.Loaded(PreviewArrivalBoards),
            onRefresh = {},
            onReorderRoutes = {},
            onRemove = {},
        )
    }
}

@Preview(
    name = "갱신 중에도 이전 도착정보 유지",
    showBackground = true,
    showSystemUi = true,
    widthDp = 412,
    heightDp = 892,
)
@Composable
fun ArrivalTabRefreshingPreview() {
    TransitBoardTheme {
        ArrivalTabContent(
            modifier = Modifier.safeDrawingPadding(),
            pairs = PreviewSavedPairs,
            arrivalState = ArrivalBoardsUiState.Loading(
                boards = PreviewSavedPairs.toInitialArrivalBoards(PreviewArrivalBoards),
                hasPreviousArrivals = true,
            ),
            locationState = ArrivalLocationUiState.Current,
            onRefresh = {},
            onReorderRoutes = {},
            onRemove = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ArrivalTabEmptyPreview() {
    TransitBoardTheme {
        ArrivalTabContent(
            pairs = emptyList(),
            arrivalState = ArrivalBoardsUiState.Idle,
            onRefresh = {},
            onReorderRoutes = {},
            onRemove = {},
        )
    }
}

private val PreviewCity = TransitCity(
    displayName = "서울특별시",
    normalizedName = "seoul",
    providerIds = ProviderCityIds(isSeoul = true),
)

private val PreviewStopA = TransitStopRef(
    displayId = "09168",
    displayName = "송천초등학교.미아뉴타운입구",
    providerIds = ProviderStopIds(seoulArsId = "09168"),
)

private val PreviewStopB = TransitStopRef(
    displayId = "01234",
    displayName = "서울역버스환승센터",
    providerIds = ProviderStopIds(seoulArsId = "01234"),
)

private val PreviewRoute104 = TransitRouteRef(
    routeNumber = RouteNumber("104"),
    providerIds = ProviderRouteIds(seoulBusRouteId = "100100009"),
)

private val PreviewRoute109 = TransitRouteRef(
    routeNumber = RouteNumber("109"),
    providerIds = ProviderRouteIds(seoulBusRouteId = "100100011"),
)

private val PreviewRouteBlue = TransitRouteRef(
    routeNumber = RouteNumber("N16"),
    providerIds = ProviderRouteIds(seoulBusRouteId = "100100020"),
)

private val PreviewSavedPairs = listOf(
    previewSavedPair(id = 1L, stop = PreviewStopA, route = PreviewRoute104, sortOrder = 0),
    previewSavedPair(id = 2L, stop = PreviewStopA, route = PreviewRoute109, sortOrder = 1),
    previewSavedPair(id = 3L, stop = PreviewStopB, route = PreviewRouteBlue, sortOrder = 2),
)

private val PreviewArrivalBoards = listOf(
    BusArrivalBoard(
        city = PreviewCity,
        stop = PreviewStopA,
        arrivals = listOf(
            BusRouteArrival.Loaded(
                route = PreviewRoute104,
                positions = previewPositions(
                    stop = PreviewStopA,
                    route = PreviewRoute104,
                    targetStopOrder = 14,
                    vehicles = listOf(
                        previewBus(
                            currentStopName = "삼양동사거리",
                            currentStopOrder = 13,
                            stopsAway = 1,
                            arrivalMessage = "2분 1초후[1번째 전]",
                            estimatedArrivalSeconds = 121,
                        ),
                        previewBus(
                            vehicleId = "108032575",
                            currentStopName = "미아사거리역",
                            currentStopOrder = 10,
                            stopsAway = 4,
                            arrivalMessage = "7분 2초후[2번째 전]",
                            estimatedArrivalSeconds = 422,
                        ),
                    ),
                ),
            ),
            BusRouteArrival.Loaded(
                route = PreviewRoute109,
                positions = previewPositions(
                    stop = PreviewStopA,
                    route = PreviewRoute109,
                    targetStopOrder = 3,
                    vehicles = listOf(
                        previewBus(
                            vehicleId = "108032576",
                            currentStopName = "우이동차고지",
                            currentStopOrder = 27,
                            stopsAway = 7,
                            arrivalMessage = null,
                            estimatedArrivalSeconds = null,
                            viaTurnaround = true,
                        ),
                    ),
                ),
            ),
        ),
    ),
    BusArrivalBoard(
        city = PreviewCity,
        stop = PreviewStopB,
        arrivals = listOf(
            BusRouteArrival.Loaded(
                route = PreviewRouteBlue,
                positions = previewPositions(
                    stop = PreviewStopB,
                    route = PreviewRouteBlue,
                    targetStopOrder = 8,
                    vehicles = emptyList(),
                ),
            ),
        ),
    ),
)

private fun previewSavedPair(
    id: Long,
    stop: TransitStopRef,
    route: TransitRouteRef,
    sortOrder: Int,
): SavedTransitRouteStopPair {
    val pair = TransitRouteStopPair(
        stopCity = PreviewCity,
        stop = stop,
        routeCity = PreviewCity,
        route = route,
    )
    return SavedTransitRouteStopPair(
        id = id,
        stopCity = pair.stopCity,
        stop = pair.stop,
        routeCity = pair.routeCity,
        route = pair.route,
        sortOrder = sortOrder,
        createdAtMillis = 0L,
        updatedAtMillis = 0L,
    )
}

private fun previewPositions(
    stop: TransitStopRef,
    route: TransitRouteRef,
    targetStopOrder: Int,
    vehicles: List<ApproachingBus>,
): BusApproachPositions =
    BusApproachPositions(
        provider = BusDataProvider.SEOUL,
        city = PreviewCity,
        routeNumber = route.routeNumber,
        stop = stop,
        providerRouteId = route.providerIds.seoulBusRouteId ?: route.routeNumber.value,
        targetStopOrder = targetStopOrder,
        vehicles = vehicles,
        fetchedAtMillis = 1_781_360_000_000L,
    )

private fun previewBus(
    vehicleId: String = "108032574",
    currentStopName: String?,
    currentStopOrder: Int,
    stopsAway: Int,
    arrivalMessage: String?,
    estimatedArrivalSeconds: Int?,
    viaTurnaround: Boolean = false,
): ApproachingBus =
    ApproachingBus(
        vehicleId = vehicleId,
        plateNumber = null,
        currentStopId = "09167",
        currentStopName = currentStopName,
        currentStopOrder = currentStopOrder,
        stopsAway = stopsAway,
        latitude = null,
        longitude = null,
        routeType = "3",
        arrivalMessage = arrivalMessage,
        estimatedArrivalSeconds = estimatedArrivalSeconds,
        viaTurnaround = viaTurnaround,
    )
