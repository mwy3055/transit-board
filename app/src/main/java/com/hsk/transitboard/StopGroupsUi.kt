package com.hsk.transitboard

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hsk.transitboard.data.bus.GeoCoordinate
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import java.util.UUID
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

private enum class ArrivalGroupSheet { Closed, Manage, Edit, DefaultTab }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupedArrivalTabContent(
    pairs: List<SavedTransitRouteStopPair>,
    arrivalState: ArrivalBoardsUiState,
    onRefresh: () -> Unit,
    onReorderRoutes: (List<SavedTransitRouteStopPair>) -> Unit,
    settings: StopGroupSettings,
    onSaveSettings: (StopGroupSettings, () -> Unit) -> Unit,
    isSaving: Boolean,
    settingsAvailable: Boolean,
    settingsError: String?,
    modifier: Modifier = Modifier,
    currentLocation: GeoCoordinate? = null,
    locationState: ArrivalLocationUiState = ArrivalLocationUiState.Idle,
    isRefreshing: Boolean = false,
    autoRefreshRemainingMillis: Long = ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS,
    onLocationAction: (() -> Unit)? = null,
    stopOrderEditing: Boolean = false,
    onStopOrderEditingChange: (Boolean) -> Unit = {},
) {
    val currentSettings by rememberUpdatedState(settings)
    val groups = settings.groups
    val defaultId = settings.effectiveDefaultTabId
    // Pager count and keys read a shared snapshot, including while a group is appended.
    val tabIds by remember { derivedStateOf { currentSettings.tabIds } }
    val pagerState = rememberPagerState(initialPage = tabIds.indexOf(defaultId), pageCount = { tabIds.size })
    val scope = rememberCoroutineScope()
    val selectedId = tabIds.getOrElse(pagerState.currentPage) { ALL_STOPS_GROUP_ID }
    var pendingGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf(ArrivalGroupSheet.Closed) }
    var editingGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    val editingGroup = groups.firstOrNull { it.id == editingGroupId }
    val allStopOrder = settings.stopOrderForTab(ALL_STOPS_GROUP_ID)
    val allStops = remember(pairs, allStopOrder) {
        buildLocationAwareStopGroups(pairs, null, stopOrder = allStopOrder).groups
    }
    val selectedGroup = groups.firstOrNull { it.id == selectedId }
    val selectedStopCount = if (selectedId == ALL_STOPS_GROUP_ID) allStops.size else {
        allStops.count { it.identity.serialized in selectedGroup?.stopKeys.orEmpty() }
    }
    var orderEditingTabId by rememberSaveable { mutableStateOf<String?>(null) }
    var draftStopKeys by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var settingsMenuExpanded by remember { mutableStateOf(false) }
    var showAppInfo by rememberSaveable { mutableStateOf(false) }
    var orderFeedbackVisible by remember { mutableStateOf(false) }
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

    fun beginStopOrderEditing(tabId: String) {
        if (isSaving || !settingsAvailable || tabId !in currentSettings.tabIds) return
        val targetGroup = currentSettings.groups.firstOrNull { it.id == tabId }
        val targetStops = buildLocationAwareStopGroups(
            pairsForStopGroup(pairs, targetGroup),
            null,
            stopOrder = currentSettings.stopOrderForTab(tabId),
        ).groups
        if (targetStops.size < 2) return
        orderEditingTabId = tabId
        draftStopKeys = targetStops.map { it.identity.serialized }
        settingsMenuExpanded = false
        sheet = ArrivalGroupSheet.Closed
        orderFeedbackVisible = false
        onStopOrderEditingChange(true)
    }

    LaunchedEffect(pendingGroupId, tabIds) {
        val id = pendingGroupId ?: return@LaunchedEffect
        val page = tabIds.indexOf(id)
        if (page >= 0) {
            pagerState.animateScrollToPage(page)
            pendingGroupId = null
        }
    }
    fun chooseDefaultTab(id: String) {
        if (!isSaving && settingsAvailable) {
            onSaveSettings(settings.copy(defaultTabId = id)) { sheet = ArrivalGroupSheet.Manage }
        }
    }
    fun editGroup(group: StopGroup?) {
        if (isSaving || !settingsAvailable) return
        editingGroupId = group?.id
        sheet = ArrivalGroupSheet.Edit
    }
    fun selectGroup(id: String) {
        scope.launch { pagerState.animateScrollToPage(tabIds.indexOf(id).coerceAtLeast(0)) }
    }

    if (stopOrderEditing) {
        val targetTabId = orderEditingTabId ?: selectedId
        val targetGroup = groups.firstOrNull { it.id == targetTabId }
        val targetExists = targetTabId in tabIds
        val targetOrder = settings.stopOrderForTab(targetTabId)
        val targetStops = remember(pairs, targetGroup, targetOrder, targetExists) {
            if (!targetExists) emptyList() else buildLocationAwareStopGroups(
                pairsForStopGroup(pairs, targetGroup), null, stopOrder = targetOrder,
            ).groups
        }
        val editorStops = stopGroupsInOrder(targetStops, draftStopKeys.orEmpty())
        StopOrderEditor(
            stops = editorStops,
            isSaving = isSaving,
            canSave = settingsAvailable && targetExists,
            errorMessage = settingsError ?: if (!targetExists) "이 목록을 찾을 수 없어요. 편집을 취소해 주세요." else null,
            onMove = { from, to ->
                if (!isSaving && from in editorStops.indices && to in editorStops.indices) {
                    draftStopKeys = editorStops.map { it.identity.serialized }.toMutableList().apply {
                        add(to, removeAt(from))
                    }
                }
            },
            onCancel = {
                if (!isSaving) {
                    draftStopKeys = null
                    orderEditingTabId = null
                    onStopOrderEditingChange(false)
                }
            },
            onSave = {
                if (!isSaving && settingsAvailable && targetTabId in currentSettings.tabIds) {
                    val nextSettings = currentSettings.withStopOrderForTab(
                        tabId = targetTabId,
                        draftOrder = (editorStops.map { it.identity.serialized } + draftStopKeys.orEmpty()).distinct(),
                        currentStopKeys = targetStops.map { it.identity.serialized },
                    )
                    onSaveSettings(nextSettings) {
                        draftStopKeys = null
                        orderEditingTabId = null
                        onStopOrderEditingChange(false)
                        orderFeedbackVersion += 1
                        orderFeedbackVisible = true
                    }
                }
            },
            modifier = modifier,
            listName = if (targetTabId == ALL_STOPS_GROUP_ID) "전체" else targetGroup?.name ?: "선택한 목록",
        )
        return
    }
    val pullState = rememberPullToRefreshState()
    PullToRefreshBox(
        modifier = modifier.fillMaxSize(),
        isRefreshing = isRefreshing,
        state = pullState,
        onRefresh = { if (pairs.isNotEmpty() && !isRefreshing) onRefresh() },
        indicator = {
            if (!isRefreshing || (arrivalState as? ArrivalBoardsUiState.Loading)?.hasPreviousArrivals != true) {
                PullToRefreshDefaults.Indicator(
                    modifier = Modifier.align(Alignment.TopCenter),
                    state = pullState,
                    isRefreshing = isRefreshing,
                )
            }
        },
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = { StopOrderCompletionFeedback(feedbackVisible = orderFeedbackVisible) },
            floatingActionButton = {
                if (pairs.isNotEmpty()) {
                    ArrivalRefreshFab(
                        remainingMillis = autoRefreshRemainingMillis,
                        isRefreshing = isRefreshing,
                        onRefresh = onRefresh,
                    )
                }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "도착 정보",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Box {
                        TextButton(onClick = { settingsMenuExpanded = true }) {
                            Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("설정", modifier = Modifier.padding(start = 6.dp))
                        }
                        DropdownMenu(
                            expanded = settingsMenuExpanded,
                            onDismissRequest = { settingsMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("정류장 순서 편집") },
                                enabled = settingsAvailable && !isSaving && selectedStopCount > 1,
                                onClick = { beginStopOrderEditing(selectedId) },
                                leadingIcon = { Icon(Icons.Default.SwapVert, contentDescription = null) },
                            )
                            DropdownMenuItem(
                                text = { Text("그룹 관리") },
                                onClick = {
                                    settingsMenuExpanded = false
                                    sheet = ArrivalGroupSheet.Manage
                                },
                                leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("앱 정보") },
                                leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                                trailingIcon = {
                                    Text(
                                        text = "v${BuildConfig.VERSION_NAME}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                onClick = {
                                    settingsMenuExpanded = false
                                    showAppInfo = true
                                },
                            )
                        }
                    }
                }
                Text(
                    text = arrivalState.statusText(),
                    modifier = Modifier.padding(start = 20.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                    LocationStatusRow(locationState, onLocationAction)
                    if (settingsError != null && !settingsAvailable) {
                        Text(settingsError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
                // All is a permanent virtual tab; it never depends on group membership.
                // With no custom groups, keep the management entry point but omit the tab bar.
                if (groups.isNotEmpty()) {
                    PrimaryScrollableTabRow(
                        selectedTabIndex = tabIds.indexOf(selectedId).coerceAtLeast(0),
                        edgePadding = 16.dp,
                        modifier = Modifier.padding(vertical = 4.dp),
                        indicator = {},
                        divider = {},
                    ) {
                        GroupTab(
                            name = "전체", count = allStops.size, selected = selectedId == ALL_STOPS_GROUP_ID,
                            onClick = { selectGroup(ALL_STOPS_GROUP_ID) },
                        )
                        groups.forEach { group ->
                            GroupTab(
                                name = group.name,
                                count = allStops.count { it.identity.serialized in group.stopKeys },
                                selected = selectedId == group.id,
                                onClick = { selectGroup(group.id) },
                            )
                        }
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    key = { page -> tabIds[page] },
                    userScrollEnabled = tabIds.size > 1,
                    verticalAlignment = Alignment.Top,
                ) { page ->
                    val pageTabId = tabIds[page]
                    val pageGroup = groups.firstOrNull { it.id == pageTabId }
                    val visiblePairs = pairsForStopGroup(pairs, pageGroup)
                    val pageStopOrder = settings.stopOrderForTab(pageTabId)
                    val visibleLocationGroups = remember(visiblePairs, currentLocation, pageStopOrder) {
                        buildLocationAwareStopGroups(visiblePairs, currentLocation, stopOrder = pageStopOrder)
                    }
                    val visibleStops = visibleLocationGroups.groups
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 100.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "정류장 ${visibleStops.size}개 · 노선 ${visiblePairs.size}개",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (visibleStops.size > 1) {
                                TextButton(
                                    onClick = { beginStopOrderEditing(pageTabId) },
                                    enabled = settingsAvailable && !isSaving,
                                ) { Text("순서 편집") }
                            }
                        }
                        if (visibleStops.isEmpty() && pageGroup == null) {
                            ArrivalEmptyState()
                        } else if (visibleStops.isEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(top = 44.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    Icons.Default.FolderOpen, contentDescription = null,
                                    modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary,
                                )
                                Text("아직 담은 정류장이 없어요", style = MaterialTheme.typography.titleMedium)
                                if (pageGroup != null) {
                                    Text(
                                        "이 그룹에서 볼 정류장을 골라 주세요.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Button(onClick = { editGroup(pageGroup) }) { Text("정류장 선택") }
                                }
                            }
                        } else {
                            StopArrivalCardsContent(
                                stopGroups = visibleStops,
                                nearbyStops = visibleLocationGroups.nearbyStops,
                                arrivalState = arrivalState,
                                onReorderRoutes = onReorderRoutes,
                                onRemove = null,
                            )
                        }
                    }
                }
            }
        }

    } // PullToRefreshBox

    if (showAppInfo) {
        AppInfoSheet(onDismiss = { showAppInfo = false })
    }

    if (sheet != ArrivalGroupSheet.Closed) {
        ModalBottomSheet(
            onDismissRequest = { if (!isSaving) sheet = ArrivalGroupSheet.Closed },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            if (isSaving) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (settingsError != null) {
                Text(settingsError, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
            }
            when (sheet) {
                ArrivalGroupSheet.Manage -> Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("그룹 관리", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(enabled = !isSaving, onClick = { sheet = ArrivalGroupSheet.Closed }) {
                            Icon(Icons.Default.Close, contentDescription = "그룹 관리 닫기")
                        }
                    }
                    Surface(
                        onClick = { if (!isSaving && settingsAvailable) sheet = ArrivalGroupSheet.DefaultTab },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("시작 탭", style = MaterialTheme.typography.labelLarge)
                                Text(
                                    groups.firstOrNull { it.id == defaultId }?.name ?: "전체",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Text("변경", style = MaterialTheme.typography.labelLarge)
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, Modifier.size(18.dp))
                        }
                    }
                    Text(
                        "앱을 새로 시작할 때 먼저 열 탭이에요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("내 그룹", modifier = Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleSmall)
                    ListItem(
                        headlineContent = { Text("전체") },
                        supportingContent = { Text("모든 정류장 ${allStops.size}개 · 항상 표시") },
                        trailingContent = { if (defaultId == ALL_STOPS_GROUP_ID) DefaultTabBadge() },
                    )
                    HorizontalDivider()
                    groups.forEach { group ->
                        Surface(onClick = { editGroup(group) }, modifier = Modifier.fillMaxWidth()) {
                            ListItem(
                                headlineContent = { Text(group.name) },
                                supportingContent = { Text("정류장 ${allStops.count { it.identity.serialized in group.stopKeys }}개") },
                                trailingContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        if (defaultId == group.id) DefaultTabBadge()
                                        Icon(Icons.Default.Edit, contentDescription = "${group.name} 편집", modifier = Modifier.size(20.dp))
                                    }
                                },
                            )
                        }
                    }
                    Button(enabled = settingsAvailable && !isSaving, onClick = { editGroup(null) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("새 그룹 만들기", Modifier.padding(start = 6.dp))
                    }
                    Text(
                        "한 정류장을 여러 그룹에 담을 수 있어요.",
                        modifier = Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ArrivalGroupSheet.DefaultTab -> Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BackHandler { if (!isSaving) sheet = ArrivalGroupSheet.Manage }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { sheet = ArrivalGroupSheet.Manage }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = "그룹 관리로 돌아가기")
                        }
                        Text("시작 탭 선택", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        "앱을 새로 시작할 때 적용돼요. 지금 보는 탭은 그대로 유지해요.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(Modifier.selectableGroup()) {
                        DefaultGroupRow("전체", "모든 정류장 ${allStops.size}개", defaultId == ALL_STOPS_GROUP_ID, {
                            chooseDefaultTab(ALL_STOPS_GROUP_ID)
                        })
                        groups.forEach { group ->
                            DefaultGroupRow(group.name, "정류장 ${allStops.count { it.identity.serialized in group.stopKeys }}개", defaultId == group.id, {
                                chooseDefaultTab(group.id)
                            })
                        }
                    }
                }
                ArrivalGroupSheet.Edit -> key(editingGroup?.id) {
                    BackHandler { if (!isSaving) sheet = ArrivalGroupSheet.Manage }
                    StopGroupEditor(
                        group = editingGroup,
                        groups = groups,
                        stops = allStops,
                        isSaving = isSaving,
                        onBack = { if (!isSaving) sheet = ArrivalGroupSheet.Manage },
                        onSave = { name, stopKeys ->
                            val edited = StopGroup(
                                id = editingGroup?.id ?: "custom-${UUID.randomUUID()}",
                                name = name,
                                stopKeys = stopKeys,
                            )
                            val nextGroups = if (editingGroup == null) groups + edited else groups.map {
                                if (it.id == edited.id) edited else it
                            }
                            if (!isSaving && settingsAvailable) {
                                onSaveSettings(settings.copy(groups = nextGroups)) {
                                    if (editingGroup == null) pendingGroupId = edited.id
                                    sheet = ArrivalGroupSheet.Closed
                                }
                            }
                        },
                    )
                }
                ArrivalGroupSheet.Closed -> Unit
            }
        }
    }
}

@Composable
private fun GroupTab(
    name: String, count: Int, selected: Boolean, onClick: () -> Unit,
) {
    val backgroundColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        animationSpec = tween(durationMillis = 160),
        label = "groupTabBackground",
    )
    Tab(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.padding(horizontal = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(backgroundColor),
        selectedContentColor = MaterialTheme.colorScheme.onPrimary,
        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, modifier = Modifier.widthIn(max = 144.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                Text(count.toString(), style = MaterialTheme.typography.labelMedium)
            }
        },
    )
}

@Composable
private fun StopGroupEditor(
    group: StopGroup?,
    groups: List<StopGroup>,
    stops: List<SavedStopGroup>,
    isSaving: Boolean,
    onBack: () -> Unit,
    onSave: (String, Set<String>) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(group?.name.orEmpty()) }
    var selectedKeys by rememberSaveable { mutableStateOf(ArrayList(group?.stopKeys.orEmpty())) }
    val trimmedName = name.trim()
    val error = if (name.isEmpty()) null else stopGroupNameError(name, groups, group?.id)
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = "저장하지 않고 돌아가기") }
            Text(if (group == null) "새 그룹" else "그룹 편집", style = MaterialTheme.typography.titleLarge)
        }
        OutlinedTextField(
            value = name,
            onValueChange = { if (it.length <= 20) name = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("그룹 이름") },
            placeholder = { Text("예: 출근, 퇴근, 주말") },
            singleLine = true,
            isError = error != null,
            supportingText = { Text(error ?: "${name.length}/20") },
        )
        Text("정류장 선택 · ${selectedKeys.size}개", style = MaterialTheme.typography.titleSmall)
        Text(
            "한 정류장을 여러 그룹에 담을 수 있어요. 체크를 해제하면 이 그룹에서만 빠져요.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        stops.forEach { stop ->
            val stopKey = stop.identity.serialized
            val checked = stopKey in selectedKeys
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)
                    .toggleable(value = checked, role = Role.Checkbox) { include ->
                        selectedKeys = ArrayList(if (include) selectedKeys + stopKey else selectedKeys - stopKey)
                    }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stop.stop.displayName ?: stop.stop.displayId, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${stop.stop.displayId} · ${stop.pairs.joinToString(" · ") { it.route.routeNumber.value }}번",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Button(
            onClick = { onSave(trimmedName, selectedKeys.toSet()) },
            enabled = !isSaving && trimmedName.isNotEmpty() && error == null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(if (group == null) "그룹 만들기" else "저장", Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
private fun DefaultGroupRow(
    name: String,
    detail: String,
    isDefault: Boolean,
    onSelect: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier.weight(1f).heightIn(min = 80.dp)
                .selectable(selected = isDefault, role = Role.RadioButton, onClick = onSelect)
                .padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RadioButton(selected = isDefault, onClick = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(
                    detail, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isDefault) {
                    DefaultTabBadge()
                }
            }
        }
    }
}

@Composable
private fun DefaultTabBadge() {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text("기본", Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
    }
}
