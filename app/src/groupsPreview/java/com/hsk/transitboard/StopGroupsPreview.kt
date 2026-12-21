package com.hsk.transitboard

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hsk.transitboard.data.bus.ApproachingBus
import com.hsk.transitboard.data.bus.BusApproachPositions
import com.hsk.transitboard.data.bus.BusArrivalBoard
import com.hsk.transitboard.data.bus.BusDataProvider
import com.hsk.transitboard.data.bus.BusRouteArrival
import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderRouteIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitStopRef
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// This source set is included only in the separate, offline groupsPreview APK.
// Device previews save group settings only in this isolated sample app; no production database is opened.
private data class DemoStopGroup(
    val id: String,
    val name: String,
    val stopKeys: Set<String>,
)

private enum class GroupSheet { Closed, Manage, Edit }
private const val AllStopsTab = "all"

@Preview(name = "전체 · 출근 · 퇴근", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun StopGroupsPreview() {
    val context = LocalContext.current
    val inspecting = LocalInspectionMode.current
    val store = remember(context, inspecting) {
        if (inspecting) null else DemoGroupSettingsStore(context)
    }
    val initial = remember(store) { store?.load() ?: DemoGroupSettings() }
    TransitBoardTheme {
        StopGroupsDemo(
            initialGroups = initial.groups,
            initialDefaultId = initial.defaultTabId,
            onSettingsChange = { store?.save(it) },
        )
    }
}

@Preview(name = "출근 그룹", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun CommuteStopGroupsPreview() {
    TransitBoardTheme { StopGroupsDemo(initialSelection = "commute") }
}

@Preview(name = "전체만 있으면 탭 숨김", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun UngroupedStopsPreview() {
    TransitBoardTheme { StopGroupsDemo(initialGroups = emptyList()) }
}

@Preview(name = "비어 있는 그룹", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun EmptyStopGroupPreview() {
    TransitBoardTheme {
        StopGroupsDemo(
            initialGroups = DemoGroups + DemoStopGroup("weekend", "주말", emptySet()),
            initialSelection = "weekend",
        )
    }
}

@Preview(name = "그룹 관리", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun ManageStopGroupsPreview() {
    TransitBoardTheme { StopGroupsDemo(initialSheet = GroupSheet.Manage) }
}

@Preview(name = "출근을 기본 탭으로 지정", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun DefaultTabStopGroupsPreview() {
    TransitBoardTheme { StopGroupsDemo(initialDefaultId = "commute") }
}

@Preview(name = "기본 탭 선택", showBackground = true, widthDp = 384, heightDp = 832)
@Composable
fun DefaultTabSettingsPreview() {
    TransitBoardTheme {
        StopGroupsDemo(initialDefaultId = "commute", initialSheet = GroupSheet.Manage)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopGroupsDemo(
    initialGroups: List<DemoStopGroup> = DemoGroups,
    initialSelection: String? = null,
    initialDefaultId: String = AllStopsTab,
    initialSheet: GroupSheet = GroupSheet.Closed,
    onSettingsChange: (DemoGroupSettings) -> Unit = {},
) {
    var groups by remember { mutableStateOf(initialGroups) }
    var defaultId by remember {
        mutableStateOf(initialDefaultId.takeIf { id -> initialGroups.any { it.id == id } } ?: AllStopsTab)
    }
    val tabIds = remember(groups) { listOf(AllStopsTab) + groups.map { it.id } }
    val pagerState = rememberPagerState(
        initialPage = tabIds.indexOf(initialSelection ?: defaultId).coerceAtLeast(0),
        pageCount = { tabIds.size },
    )
    val scope = rememberCoroutineScope()
    val selectedId = tabIds.getOrElse(pagerState.currentPage) { AllStopsTab }
    var pendingGroupId by remember { mutableStateOf<String?>(null) }
    var pairs by remember { mutableStateOf(DemoPairs) }
    var sheet by remember { mutableStateOf(initialSheet) }
    var editingGroup by remember { mutableStateOf<DemoStopGroup?>(null) }
    var remainingMillis by remember { mutableLongStateOf(ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS) }
    var refreshing by remember { mutableStateOf(false) }
    val allStops = buildLocationAwareStopGroups(pairs, currentLocation = null).groups
    val activeGroup = groups.firstOrNull { it.id == selectedId }
    val activePairs = pairs.filter { pair ->
        activeGroup == null || savedStopIdentity(pair.stopCity, pair.stop).serialized in activeGroup.stopKeys
    }
    val boards = DemoBoards
    val arrivalState = if (refreshing) {
        ArrivalBoardsUiState.Loading(boards = boards, hasPreviousArrivals = true)
    } else {
        ArrivalBoardsUiState.Loaded(boards)
    }

    // Wait for a newly created group to become a pager page before navigating to it.
    LaunchedEffect(pendingGroupId, tabIds) {
        val groupId = pendingGroupId ?: return@LaunchedEffect
        val page = tabIds.indexOf(groupId)
        if (page >= 0) {
            pagerState.animateScrollToPage(page)
            pendingGroupId = null
        }
    }

    LaunchedEffect(refreshing) {
        if (refreshing) {
            delay(700)
            remainingMillis = ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS
            refreshing = false
        } else {
            while (remainingMillis > 0L) {
                delay(ARRIVAL_AUTO_REFRESH_TIMER_TICK_MILLIS)
                remainingMillis = (remainingMillis - ARRIVAL_AUTO_REFRESH_TIMER_TICK_MILLIS).coerceAtLeast(0L)
            }
            refreshing = true
        }
    }

    fun chooseDefaultTab(id: String) {
        defaultId = id
        onSettingsChange(DemoGroupSettings(groups, id))
    }

    fun editGroup(group: DemoStopGroup?) {
        editingGroup = group
        sheet = GroupSheet.Edit
    }

    fun selectGroup(id: String) {
        scope.launch { pagerState.animateScrollToPage(tabIds.indexOf(id).coerceAtLeast(0)) }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        floatingActionButton = {
            if (activePairs.isNotEmpty()) {
                ArrivalRefreshFab(
                    remainingMillis = remainingMillis,
                    isRefreshing = refreshing,
                    onRefresh = { refreshing = true },
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "도착 정보",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = { sheet = GroupSheet.Manage }) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("그룹 관리", modifier = Modifier.padding(start = 6.dp))
                }
            }
            Text(
                text = if (refreshing) "갱신 중" else "방금 갱신",
                modifier = Modifier.padding(start = 20.dp, bottom = 16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
                        name = "전체", count = allStops.size, selected = selectedId == AllStopsTab,
                        isDefault = defaultId == AllStopsTab,
                        onClick = { selectGroup(AllStopsTab) },
                    )
                    groups.forEach { group ->
                        GroupTab(
                            name = group.name,
                            count = allStops.count { it.identity.serialized in group.stopKeys },
                            selected = selectedId == group.id,
                            isDefault = defaultId == group.id,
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
                val pageGroup = groups.firstOrNull { it.id == tabIds[page] }
                val visiblePairs = pairs.filter { pair ->
                    pageGroup == null || savedStopIdentity(pair.stopCity, pair.stop).serialized in pageGroup.stopKeys
                }
                val visibleStops = buildLocationAwareStopGroups(visiblePairs, currentLocation = null).groups
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 100.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = "정류장 ${visibleStops.size}개 · 노선 ${visiblePairs.size}개",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (visibleStops.isEmpty()) {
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
                            nearbyStops = emptyList(),
                            arrivalState = arrivalState,
                            onReorderRoutes = { reordered ->
                                val orderById = reordered.mapIndexed { index, pair -> pair.id to index }.toMap()
                                val ordered = reordered.sortedBy { orderById.getValue(it.id) }.iterator()
                                pairs = pairs.map { if (it.id in orderById) ordered.next().copy(sortOrder = it.sortOrder) else it }
                            },
                            onRemove = { removed -> pairs = pairs.filterNot { it.id == removed.id } },
                        )
                    }
                }
            }
        }
    }

    if (sheet != GroupSheet.Closed) {
        ModalBottomSheet(
            onDismissRequest = { sheet = GroupSheet.Closed },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            when (sheet) {
                GroupSheet.Manage -> Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("그룹 관리", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = { sheet = GroupSheet.Closed }) {
                            Icon(Icons.Default.Close, contentDescription = "그룹 관리 닫기")
                        }
                    }
                    Text(
                        "출근길, 퇴근길에 필요한 정류장을 묶어 보세요.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "처음 열 탭", modifier = Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        "앱을 열면 선택한 탭을 먼저 보여드려요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(Modifier.selectableGroup()) {
                        DefaultGroupRow(
                            name = "전체",
                            detail = "모든 정류장 ${allStops.size}개 · 항상 표시",
                            isDefault = defaultId == AllStopsTab,
                            onSelect = { chooseDefaultTab(AllStopsTab) },
                        )
                        HorizontalDivider()
                        groups.forEach { group ->
                            DefaultGroupRow(
                                name = group.name,
                                detail = "정류장 ${allStops.count { it.identity.serialized in group.stopKeys }}개",
                                isDefault = defaultId == group.id,
                                onSelect = { chooseDefaultTab(group.id) },
                                onEdit = { editGroup(group) },
                            )
                        }
                    }
                    Button(onClick = { editGroup(null) }, modifier = Modifier.fillMaxWidth()) {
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
                GroupSheet.Edit -> key(editingGroup?.id) {
                    StopGroupEditor(
                        group = editingGroup,
                        groups = groups,
                        stops = allStops,
                        onBack = { sheet = GroupSheet.Manage },
                        onSave = { name, stopKeys ->
                            val edited = DemoStopGroup(
                                id = editingGroup?.id ?: "custom-${UUID.randomUUID()}",
                                name = name,
                                stopKeys = stopKeys,
                            )
                            groups = if (editingGroup == null) groups + edited else groups.map {
                                if (it.id == edited.id) edited else it
                            }
                            onSettingsChange(DemoGroupSettings(groups, defaultId))
                            pendingGroupId = edited.id
                            sheet = GroupSheet.Closed
                        },
                    )
                }
                GroupSheet.Closed -> Unit
            }
        }
    }
}

@Composable
private fun GroupTab(
    name: String, count: Int, selected: Boolean, isDefault: Boolean, onClick: () -> Unit,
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
                if (isDefault) {
                    Icon(Icons.Default.Home, contentDescription = "기본 탭", modifier = Modifier.size(16.dp))
                }
                Text(name, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                Text(count.toString(), style = MaterialTheme.typography.labelMedium)
            }
        },
    )
}

@Composable
private fun StopGroupEditor(
    group: DemoStopGroup?,
    groups: List<DemoStopGroup>,
    stops: List<SavedStopGroup>,
    onBack: () -> Unit,
    onSave: (String, Set<String>) -> Unit,
) {
    var name by remember { mutableStateOf(group?.name.orEmpty()) }
    var selectedKeys by remember { mutableStateOf(group?.stopKeys.orEmpty()) }
    val trimmedName = name.trim()
    val error = when {
        trimmedName == "전체" -> "'전체'는 모든 정류장 보기용 이름이에요. 다른 이름을 입력해 주세요."
        groups.any { it.id != group?.id && it.name == trimmedName } -> "이미 사용 중인 그룹 이름이에요."
        else -> null
    }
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
            "선택한 정류장의 모든 노선을 함께 보여드려요.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        stops.forEach { stop ->
            val stopKey = stop.identity.serialized
            val checked = stopKey in selectedKeys
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)
                    .toggleable(value = checked, role = Role.Checkbox) { include ->
                        selectedKeys = if (include) selectedKeys + stopKey else selectedKeys - stopKey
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
            onClick = { onSave(trimmedName, selectedKeys) },
            enabled = trimmedName.isNotEmpty() && error == null,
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
    onEdit: (() -> Unit)? = null,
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
                    Text("기본 탭", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (onEdit != null) {
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "$name 편집") }
        }
    }
}

private data class DemoGroupSettings(
    val groups: List<DemoStopGroup> = DemoGroups,
    val defaultTabId: String = AllStopsTab,
)

// Save groups together with the default id so newly created groups can also open on the next launch.
// LocalInspectionMode keeps Android Studio previews deterministic and free of storage access.
private class DemoGroupSettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("stop_groups_sample", Context.MODE_PRIVATE)

    fun load(): DemoGroupSettings = runCatching {
        val saved = preferences.getString("settings", null) ?: return DemoGroupSettings()
        val json = JSONObject(saved)
        val rows = json.getJSONArray("groups")
        val groups = List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val keys = row.getJSONArray("stopKeys")
            DemoStopGroup(
                id = row.getString("id"),
                name = row.getString("name"),
                stopKeys = (0 until keys.length()).map { keys.getString(it) }.toSet(),
            )
        }
        val defaultId = json.optString("defaultTabId", AllStopsTab)
        DemoGroupSettings(groups, defaultId.takeIf { id -> groups.any { it.id == id } } ?: AllStopsTab)
    }.getOrElse { DemoGroupSettings() }

    fun save(settings: DemoGroupSettings) {
        val rows = JSONArray()
        settings.groups.forEach { group ->
            rows.put(
                JSONObject().put("id", group.id).put("name", group.name)
                    .put("stopKeys", JSONArray(group.stopKeys.toList())),
            )
        }
        val json = JSONObject().put("groups", rows).put("defaultTabId", settings.defaultTabId)
        preferences.edit().putString("settings", json.toString()).apply()
    }
}

private val DemoCity = TransitCity("서울특별시", "seoul", ProviderCityIds(isSeoul = true))
private val DemoStops = listOf(
    TransitStopRef("09168", "송천초등학교.미아뉴타운입구", ProviderStopIds(seoulArsId = "09168")),
    TransitStopRef("02007", "서울역버스환승센터", ProviderStopIds(seoulArsId = "02007")),
    TransitStopRef("02128", "시청앞", ProviderStopIds(seoulArsId = "02128")),
    TransitStopRef("01014", "종로2가", ProviderStopIds(seoulArsId = "01014")),
)
private val DemoGroups = listOf(
    DemoStopGroup("commute", "출근", DemoStops.take(2).map { savedStopIdentity(DemoCity, it).serialized }.toSet()),
    DemoStopGroup("home", "퇴근", DemoStops.slice(1..2).map { savedStopIdentity(DemoCity, it).serialized }.toSet()),
)
private val DemoPairs = listOf(
    0 to "104", 0 to "109", 1 to "151", 2 to "150", 2 to "172", 3 to "143",
).mapIndexed { index, (stopIndex, number) ->
    SavedTransitRouteStopPair(
        id = index + 1L,
        stopCity = DemoCity,
        stop = DemoStops[stopIndex],
        routeCity = DemoCity,
        route = TransitRouteRef(RouteNumber(number), ProviderRouteIds(seoulBusRouteId = "demo-$number")),
        sortOrder = index,
        createdAtMillis = 0L,
        updatedAtMillis = 0L,
    )
}
private val DemoBoards = DemoStops.map { stop ->
    BusArrivalBoard(
        city = DemoCity,
        stop = stop,
        arrivals = DemoPairs.filter { it.stop == stop }.map { pair ->
            BusRouteArrival.Loaded(
                route = pair.route,
                positions = BusApproachPositions(
                    provider = BusDataProvider.SEOUL,
                    city = DemoCity,
                    routeNumber = pair.route.routeNumber,
                    stop = stop,
                    providerRouteId = "demo-${pair.route.routeNumber.value}",
                    targetStopOrder = 12,
                    vehicles = listOf(
                        demoBus(pair.id, 2 + (pair.id % 3).toInt(), 2),
                        demoBus(pair.id + 10, 8 + (pair.id % 3).toInt(), 5),
                    ),
                    fetchedAtMillis = 0L,
                ),
            )
        },
    )
}

private fun demoBus(id: Long, minutes: Int, stopsAway: Int) = ApproachingBus(
    vehicleId = "demo-$id",
    plateNumber = null,
    currentStopId = "demo-stop-$id",
    currentStopName = if (stopsAway == 2) "이전 정류장" else "이동 중",
    currentStopOrder = 12 - stopsAway,
    stopsAway = stopsAway,
    latitude = null,
    longitude = null,
    routeType = "3",
    arrivalMessage = "${minutes}분 후",
    estimatedArrivalSeconds = minutes * 60,
)
