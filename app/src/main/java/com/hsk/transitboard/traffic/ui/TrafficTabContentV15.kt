package com.hsk.transitboard.traffic.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.hsk.transitboard.traffic.*
import com.hsk.transitboard.traffic.live.*
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class TrafficTabEnvironment(
    val credentials: TrafficCredentials,
    val transport: TrafficTransport,
    val storageRoot: File,
    val nowMillis: () -> Long = System::currentTimeMillis,
)

@Composable
fun TrafficTabContent(
    modifier: Modifier = Modifier,
    credentials: TrafficCredentials = TrafficCredentials(),
) {
    TrafficTabContentWithEnvironment(null, modifier, credentials)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrafficTabContentWithEnvironment(
    environment: TrafficTabEnvironment?,
    modifier: Modifier = Modifier,
    credentials: TrafficCredentials = TrafficCredentials(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activeCredentials = environment?.credentials ?: credentials
    val transport = remember { environment?.transport ?: KtorTrafficTransport() }
    DisposableEffect(transport) { onDispose { (transport as? java.io.Closeable)?.close() } }
    val catalogue = remember(activeCredentials, transport) {
        LiveJourneyCatalogue(activeCredentials, transport, context.assets.open("traffic/rail-catalogue-usecase-v1.json").bufferedReader().use { it.readText() })
    }
    val store = remember { FileJourneyRevisionStore(File(environment?.storageRoot ?: context.filesDir, "traffic-journeys-v1"), nowMillis = environment?.nowMillis ?: System::currentTimeMillis) }
    val itsPolicy = remember(context) { ItsEventRequestPolicy(File(environment?.storageRoot ?: context.filesDir, "its-query-v1/eventInfo"), nowMillis = environment?.nowMillis ?: System::currentTimeMillis) }
    val repository = remember(activeCredentials, transport, itsPolicy) {
        LiveTrafficRepository(activeCredentials, transport, itsPolicy = itsPolicy, nowMillis = environment?.nowMillis ?: System::currentTimeMillis)
    }
    val coordinator = remember(repository) { TrafficTabCoordinator(scope, repository) }
    val state by coordinator.state.collectAsState()
    var journeys by remember { mutableStateOf<List<SavedJourney>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var storeProblem by remember { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(store) {
        try {
            val loaded = store.load()
            journeys = loaded.journeys
            if (loaded.problems.isNotEmpty()) storeProblem = "일부 경로 기록을 읽지 못했습니다. 기존 기록은 보존되어 있습니다."
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) { storeProblem = "저장한 경로를 읽지 못했습니다."
        } finally { loading = false }
    }
    val selected = journeys.firstOrNull { it.id == selectedId } ?: journeys.firstOrNull()
    val owner = context as? LifecycleOwner
    var foreground by remember { mutableStateOf(owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            foreground = owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }
    DisposableEffect(coordinator, selected?.requestKey(), editing, foreground) {
        if (!editing && foreground) coordinator.onTabOpened(selected) else coordinator.onTabClosed()
        onDispose { coordinator.onTabClosed() }
    }
    fun edit(journey: SavedJourney?) { editingId = journey?.id; saveError = null; editing = true }
    Box(modifier.fillMaxSize()) {
        if (loading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else if (editing) JourneyEditorScreen(
            initial = journeys.firstOrNull { it.id == editingId }, catalogue = catalogue,
            saving = saving, error = saveError, onBack = { if (!saving) editing = false },
            onSave = { draft ->
                if (!saving) scope.launch {
                    saving = true
                    try {
                        val initial = journeys.firstOrNull { it.id == editingId }
                        val saved = store.save(draft, initial?.revision)
                        journeys = journeys.filterNot { it.id == saved.id } + saved
                        selectedId = saved.id; editing = false
                    } catch (cancelled: CancellationException) { throw cancelled
                    } catch (failure: JourneyRevisionConflict) { saveError = failure.message
                    } catch (failure: IllegalArgumentException) { saveError = failure.message
                    } catch (_: Exception) { saveError = "경로를 저장하지 못했습니다. 이전 기록은 보존됩니다."
                    } finally { saving = false }
                }
            })
        else Column(Modifier.fillMaxSize()) {
            TopAppBar(windowInsets = WindowInsets(0, 0, 0, 0), title = { Text("교통") }, actions = {
                IconButton(onClick = { edit(null) }, enabled = storeProblem == null) { Icon(Icons.Default.Add, "경로 추가") }
            })
            if (selected == null) EmptyJourneyScreen({ edit(null) }, storeProblem)
            else TrafficJourneyDashboard(journeys, selected, state, storeProblem,
                observations = state.report?.let { repository.observations(it.requestKey) }.orEmpty(),
                onSelected = { selectedId = it }, onEdit = { edit(selected) }, onRefresh = coordinator::refresh)
        }
    }
}

private val journeyLegSaver = listSaver<SnapshotStateList<JourneyLeg>, String>(
    save = { rows -> rows.map { trafficJson.encodeToString(JourneyLeg.serializer(), it) } },
    restore = { rows -> mutableStateListOf<JourneyLeg>().also { list ->
        rows.forEach { list.add(trafficJson.decodeFromString(JourneyLeg.serializer(), it)) }
    } },
)


@Composable
internal fun TrafficJourneyDashboard(
    journeys: List<SavedJourney>,
    journey: SavedJourney,
    state: TrafficTabState,
    storeProblem: String?,
    observations: List<SourceObservation>,
    onSelected: (String) -> Unit,
    onEdit: () -> Unit,
    onRefresh: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var sourcesOpen by rememberSaveable(journey.id) { mutableStateOf(false) }
    var historyOpen by rememberSaveable(journey.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (storeProblem != null) MessagePanel(storeProblem, error = true)
        OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Row(Modifier.fillMaxWidth().clickable { menu = true }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(journey.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Default.ArrowDropDown, "경로 선택")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            journeys.forEach { item ->
                                DropdownMenuItem(text = { Text(item.name) },
                                    onClick = { menu = false; onSelected(item.id) },
                                    trailingIcon = { if (item.id == journey.id) Icon(Icons.Default.Check, null) })
                            }
                        }
                    }
                    IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "경로 수정") }
                }
                journey.legs.forEachIndexed { index, leg ->
                    JourneyLegRow(leg, index, compact = true)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("운행 영향", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(state.report?.let { timeLabel(it.queriedAtMillis) + " 확인 · 한국시간" } ?: "정보를 조회해 주세요.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onRefresh, enabled = !state.loading) {
                if (state.loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (state.loading) "조회 중" else "새로고침")
            }
        }
        state.error?.let {
            MessagePanel(it + if (state.report != null) "\n마지막으로 조회한 정보를 표시합니다." else "", error = true)
        }
        val report = state.report
        if (report == null && state.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (report != null) {
            val assessment = report.assessment
            val reportedRoadEvents = assessment.history.filter { item ->
                val event = item.incident
                event.identity.provider == "its-event" && event.state == IncidentState.UNKNOWN &&
                    event.reportedAtMillis <= report.queriedAtMillis &&
                    (event.startsAtMillis ?: event.reportedAtMillis) <= report.queriedAtMillis &&
                    (event.validUntilMillis ?: Long.MAX_VALUE) >= report.queriedAtMillis
            }
            val history = (assessment.history - reportedRoadEvents.toSet()).distinctRailNoticeCards()
            assessment.related.distinctRailNoticeCards().forEach { IncidentCard(it, journey.legs, report.queriedAtMillis) }
            (assessment.nearby + reportedRoadEvents).forEach { IncidentCard(it, journey.legs, report.queriedAtMillis) }

            observations.filter { it.showInOverview }.forEach { ObservationPanel(it) }
            report.failures.forEach { failure ->
                MessagePanel(failure.source + " · " + failure.message, error = true)
            }
            if (assessment.related.isEmpty() && assessment.nearby.isEmpty() &&
                reportedRoadEvents.isEmpty() && observations.none { it.showInOverview } && report.failures.isEmpty()) {
                Text(
                    if (report.outcome == TrafficFetchOutcome.UNAVAILABLE) "이 경로의 운행 정보를 받아오지 못했어요."
                    else "이번 조회에 표시할 운행 공지나 주변 제보가 없어요.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (history.isNotEmpty()) {
                TextButton(onClick = { historyOpen = !historyOpen }) {
                    Text(if (historyOpen) "지난 공지·제보 접기" else "지난 공지·제보 " + history.size + "건")
                }
                if (historyOpen) history.forEach { IncidentCard(it, journey.legs, report.queriedAtMillis) }
            }

            val details = observations.filterNot { it.showInOverview }
            if (details.isNotEmpty()) {
                TextButton(onClick = { sourcesOpen = !sourcesOpen }) {
                    Text(if (sourcesOpen) "조회 상세 접기" else "조회 상세")
                }
                if (sourcesOpen) details.forEach { ObservationPanel(it) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ObservationPanel(observation: SourceObservation) {
    MessagePanel(
        observation.title + "\n" + observation.detail +
            (observation.updatedAtMillis?.let { "\n" + timeLabel(it) + " 수신" } ?: ""),
    )
}

// Coverage and recovery are leg-specific. Collapse matching cards only within each display section.
internal fun List<AssessedTrafficIncident>.distinctRailNoticeCards(): List<AssessedTrafficIncident> {
    val seen = mutableSetOf<Pair<TransitIdentity, IncidentState>>()
    return filter { item ->
        val incident = item.incident
        val publication = incident.railNotice?.publicationId ?: return@filter true
        seen.add(publication to incident.state)
    }
}

@Composable
private fun IncidentCard(item: AssessedTrafficIncident, legs: List<JourneyLeg>, checkedAt: Long) {
    val incident = item.incident
    val rail = incident.railNotice
    val isIts = incident.identity.provider == "its-event"
    val roadLocation = if (isIts) busRoadIncidentLocation(incident, legs) else null
    val scheduled = rail != null && incident.startsAtMillis?.let { it > checkedAt } == true
    val label = when {
        scheduled -> "운행 변경 예정"
        rail != null -> when (rail.status) {
            RailNoticeStatus.DELAY -> "지연 운행 공지"
            RailNoticeStatus.SUSPENDED -> "운행 중단 공지"
            RailNoticeStatus.BYPASS -> "무정차 통과 공지"
            RailNoticeStatus.RESUMED -> "운행 재개·조치 종료 공지"
            RailNoticeStatus.OTHER -> "운행 공지"
        }
        item.relevance == TrafficRelevance.ON_ROUTE -> "경로상 교통정보"
        incident.roadSnapshotAtMillis != null -> "저장한 주변 제보"
        isIts || item.relevance == TrafficRelevance.NEARBY -> "주변 도로 제보"
        else -> item.explanation
    }
    val scope = roadLocation?.let { location ->
        val line = location.leg.label.let { if (it.all(Char::isDigit)) it + "번" else it }
        val kind = if (location.stop.boardingAllowed) "정류장" else "경유 지점"
        val distance = kotlin.math.round(location.distanceMeters).toInt()
        "$line · ${location.stop.name} " + kind + "에서 약 " + distance + "m"
    }
    val emphasized = item.relevance == TrafficRelevance.ON_ROUTE ||
        (!scheduled && item.relevance == TrafficRelevance.LINE_NOTICE && rail != null &&
            rail.status in setOf(RailNoticeStatus.DELAY, RailNoticeStatus.SUSPENDED, RailNoticeStatus.BYPASS))
    val color = if (emphasized) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val details = when {
        isIts -> readableItsMessage(incident.description)
        rail != null -> railNoticeBody(incident.description, incident.reportedAtMillis)
        else -> incident.description.trim()
    }
    val posted = incident.sourceName + " · " +
        if (rail != null) timeLabel(incident.reportedAtMillis) + " 발표" else timeLabel(incident.reportedAtMillis) + " 제보 시작"
    val until = if (isIts) incident.validUntilMillis ?: incident.endedAtMillis else null

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = color)
            Text(incident.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (scope != null) {
                Text(scope, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (details.isNotBlank() && details != incident.title) {
                Text(details, style = MaterialTheme.typography.bodyMedium)
            }
            if (item.relevance == TrafficRelevance.HISTORY && incident.state != IncidentState.UNKNOWN) {
                Text(item.explanation, style = MaterialTheme.typography.bodySmall)
            }
            if (scheduled) {
                Text("시작 예정 " + timeLabel(requireNotNull(incident.startsAtMillis)), style = MaterialTheme.typography.bodySmall)
            }
            Text(posted, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (until != null) {
                Text("제보 종료 시각 " + timeLabel(until), style = MaterialTheme.typography.bodySmall)
            }
            incident.roadSnapshotAtMillis?.let {
                Text(timeLabel(it) + " 저장본", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private val railPublicationSuffix = Regex("""\s+(\d{2}-\d{2} +\d{2}:\d{2}:\d{2})\z""")

private fun railNoticeBody(description: String, reportedAtMillis: Long): String {
    val body = description.trim()
    val suffix = railPublicationSuffix.find(body) ?: return body
    val message = body.substring(0, suffix.range.first).trimEnd()
    if (message.isEmpty() || message.last() in ":~～–—") return body

    // The provider's appended clock can be a few minutes earlier than the publication field.
    val publication = Calendar.getInstance(TimeZone.getTimeZone("Asia/Seoul")).apply {
        timeInMillis = reportedAtMillis
    }
    val year = publication.get(Calendar.YEAR)
    val appendedAt = parseTrafficTime("$year-" + suffix.groupValues[1].replace(Regex(" +"), " ")) ?: return body
    return if (abs(appendedAt - reportedAtMillis) <= 5 * 60_000L) message else body
}

@Composable
private fun MessagePanel(message: String, error: Boolean = false) {
    Surface(
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(if (error) Icons.Default.WarningAmber else Icons.Default.Info, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun JourneyLegRow(leg: JourneyLeg, index: Int, compact: Boolean = false) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Icon(if (leg.mode == JourneyMode.BUS) Icons.Default.DirectionsBus else Icons.Default.Train,
                null, Modifier.padding(10.dp).size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(leg.label + if (leg.mode == JourneyMode.BUS && leg.label.all { it.isDigit() }) "번" else "",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text(leg.directionLabel, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(leg.boarding.name + " → " + leg.alighting.name,
                style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun EmptyJourneyScreen(onAdd: () -> Unit, problem: String?) {
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Default.Route, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Text("자주 이용하는 경로를 담아보세요", style = MaterialTheme.typography.titleLarge)
            Text("버스와 전철의 이용 구간을 연결해\n내 경로의 교통 소식을 모아볼 수 있어요.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (problem != null) MessagePanel(problem, true)
            Button(onClick = onAdd) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("경로 만들기") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JourneyEditorScreen(
    initial: SavedJourney?,
    catalogue: LiveJourneyCatalogue,
    saving: Boolean,
    error: String?,
    onBack: () -> Unit,
    onSave: (JourneyDraft) -> Unit,
) {
    var name by rememberSaveable(initial?.id) { mutableStateOf(initial?.name ?: "새 경로") }
    val legs = rememberSaveable(initial?.id, saver = journeyLegSaver) { mutableStateListOf<JourneyLeg>().also { it.addAll(initial?.legs.orEmpty()) } }
    val id = rememberSaveable(initial?.id) { initial?.id ?: java.util.UUID.randomUUID().toString() }
    var sheetVisible by rememberSaveable { mutableStateOf(false) }
    var editingLegIndex by rememberSaveable { mutableIntStateOf(-1) }
    BackHandler(enabled = !saving, onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text(if (initial == null) "경로 만들기" else "경로 수정") },
                navigationIcon = { IconButton(onClick = onBack, enabled = !saving) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
            )
        },
        bottomBar = {
            Surface {
                Button(onClick = { onSave(JourneyDraft(id, name, legs.toList())) },
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    enabled = !saving && name.isNotBlank() && legs.isNotEmpty()) {
                    Text(if (saving) "저장 중…" else "경로 저장")
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("경로 이름") },
                modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !saving)
            Text("이용 구간", style = MaterialTheme.typography.titleMedium)
            legs.forEachIndexed { index, leg ->
                OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        JourneyLegRow(leg, index)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { val row = legs.removeAt(index); legs.add(index - 1, row) },
                                enabled = !saving && index > 0) { Icon(Icons.Default.ArrowUpward, "구간 위로") }
                            IconButton(onClick = { val row = legs.removeAt(index); legs.add(index + 1, row) },
                                enabled = !saving && index < legs.lastIndex) { Icon(Icons.Default.ArrowDownward, "구간 아래로") }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { editingLegIndex = index; sheetVisible = true }, enabled = !saving) { Text("구간 수정") }
                            TextButton(onClick = { legs.removeAt(index) }, enabled = !saving) { Text("빼기") }
                        }
                    }
                }
            }
            OutlinedButton(onClick = { editingLegIndex = -1; sheetVisible = true },
                modifier = Modifier.fillMaxWidth(), enabled = !saving) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("교통수단 추가")
            }
            if (legs.size > 1) Text("위·아래 버튼으로 환승 순서를 바꿀 수 있어요.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            error?.let { MessagePanel(it, true) }
        }
    }
    if (sheetVisible) {
        JourneyLegSheet(
            initial = legs.getOrNull(editingLegIndex),
            catalogue = catalogue,
            onDismiss = { sheetVisible = false },
            onApply = { leg ->
                if (editingLegIndex in legs.indices) legs[editingLegIndex] = leg else legs.add(leg)
                sheetVisible = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JourneyLegSheet(
    initial: JourneyLeg?, catalogue: LiveJourneyCatalogue,
    onDismiss: () -> Unit, onApply: (JourneyLeg) -> Unit,
) {
    var mode by rememberSaveable { mutableStateOf(initial?.mode ?: JourneyMode.BUS) }
    var region by rememberSaveable { mutableStateOf(when (initial?.line?.provider) { "gbis" -> "경기"; "tago-23" -> "인천"; else -> "서울" }) }
    var query by rememberSaveable { mutableStateOf(initial?.label ?: "") }
    var candidates by remember { mutableStateOf<List<JourneyLinePattern>>(emptyList()) }
    var messages by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var chosenPatternJson by rememberSaveable { mutableStateOf(initial?.let {
        trafficJson.encodeToString(JourneyLinePattern.serializer(),
            JourneyLinePattern(it.line, it.label, it.mode, it.region, it.direction, it.directionLabel, it.sourceRevision, it.stops))
    }) }
    val pattern = remember(chosenPatternJson) {
        chosenPatternJson?.let { trafficJson.decodeFromString(JourneyLinePattern.serializer(), it) }
    }
    var fromOrder by rememberSaveable { mutableIntStateOf(initial?.boarding?.order ?: 0) }
    var toOrder by rememberSaveable { mutableIntStateOf(initial?.alighting?.order ?: 0) }
    var retry by remember { mutableIntStateOf(0) }
    var initialPatternResolved by rememberSaveable(initial?.id) { mutableStateOf(initial == null || initial.mode != JourneyMode.RAIL) }
    LaunchedEffect(initial?.id) {
        if (!initialPatternResolved && initial != null) {
            val full = catalogue.pattern(initial.line, initial.direction)
            if (full != null) {
                chosenPatternJson = trafficJson.encodeToString(JourneyLinePattern.serializer(), full)
                fromOrder = full.stops.firstOrNull { it.identity == initial.boarding.identity }?.order ?: fromOrder
                toOrder = full.stops.firstOrNull { it.identity == initial.alighting.identity }?.order ?: toOrder
            }
            initialPatternResolved = true
        }
    }
    LaunchedEffect(mode, region, query, retry) {
        loading = true; messages = emptyList(); candidates = emptyList()
        delay(350)
        try {
            val result = catalogue.searchIn(region, mode, query)
            candidates = result.patterns; messages = result.messages
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) { messages = listOf("노선을 조회하지 못했습니다. 다시 검색해 주세요.")
        } finally { loading = false }
    }
    fun select(value: JourneyLinePattern) {
        if (value.boardingChoices().size < 2) {
            messages = listOf("승하차 가능한 정류장·역이 부족한 노선입니다.")
            return
        }
        chosenPatternJson = trafficJson.encodeToString(JourneyLinePattern.serializer(), value)
        fromOrder = value.boardingChoices().first().order
        toOrder = if (value.circular) value.boardingChoices()[1].order else value.boardingChoices().last().order
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(if (initial == null) "교통수단 추가" else "이용 구간 수정", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                JourneyMode.entries.forEach { item ->
                    FilterChip(selected = mode == item, onClick = {
                        mode = item; query = ""; chosenPatternJson = null; fromOrder = 0; toOrder = 0
                    }, label = { Text(if (item == JourneyMode.BUS) "버스" else "전철") })
                }
            }
            if (mode == JourneyMode.BUS) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("서울", "경기", "인천").forEach { value ->
                    FilterChip(selected = region == value, onClick = { region = value; chosenPatternJson = null },
                        label = { Text(value) })
                }
            } else Text("전철은 2호선 순환·4호선·신분당선·수인분당선을 선택할 수 있습니다.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(query, onValueChange = { query = it },
                label = { Text(if (mode == JourneyMode.BUS) "버스 번호" else "노선 또는 역 이름") },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            messages.forEach { MessagePanel(it) }
            if (messages.isNotEmpty()) TextButton(onClick = { retry++ }) { Text("다시 검색") }
            if (!loading && candidates.isEmpty() && messages.isEmpty())
                Text(if (query.isBlank() && mode == JourneyMode.BUS) "버스 번호를 입력해 주세요." else "검색된 노선이 없습니다.")
            ChoiceField("노선·방향", pattern?.let { it.label + " · " + it.region + " · " + it.directionLabel } ?: "노선을 선택해 주세요.",
                candidates.map { it.label + " · " + it.region + " · " + it.directionLabel }) { select(candidates[it]) }
            val selected = pattern
            if (selected != null) {
                val choices = selected.boardingChoices()
                val board = if (selected.circular) choices else choices.filter { row -> choices.any { it.order > row.order } }
                ChoiceField("승차 지점", selected.stops.firstOrNull { it.order == fromOrder }?.let(selected::stopChoiceLabel) ?: "선택해 주세요.",
                    board.map(selected::stopChoiceLabel)) { index ->
                    fromOrder = board[index].order
                    if (selected.circular) {
                        if (toOrder == fromOrder) toOrder = choices[(choices.indexOf(board[index]) + 1) % choices.size].order
                    } else if (toOrder <= fromOrder) toOrder = choices.first { it.order > fromOrder }.order
                }
                val alight = choices.filter { if (selected.circular) it.order != fromOrder else it.order > fromOrder }
                ChoiceField("하차 지점", selected.stops.firstOrNull { it.order == toOrder }?.let(selected::stopChoiceLabel) ?: "선택해 주세요.",
                    alight.map(selected::stopChoiceLabel)) { index -> toOrder = alight[index].order }
                Text("정류장·역은 운행 순서대로 표시합니다. 직통 운행과 최적 환승을 보장하지 않습니다.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = { selected?.let { onApply(it.selectLeg(fromOrder, toOrder, initial?.id ?: java.util.UUID.randomUUID().toString())) } },
                enabled = selected != null && fromOrder > 0 && (if (selected.circular) toOrder != fromOrder else toOrder > fromOrder) &&
                    selected.boardingChoices().any { it.order == fromOrder } &&
                    selected.boardingChoices().any { it.order == toOrder },
                modifier = Modifier.fillMaxWidth()) { Text("이용 구간 담기") }
            Spacer(Modifier.height(24.dp))
        }
    }
}


@Composable
private fun ChoiceField(label: String, value: String, choices: List<String>, onChoice: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedCard(modifier = Modifier.fillMaxWidth().clickable(enabled = choices.isNotEmpty()) { expanded = true },
            shape = RoundedCornerShape(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Icon(Icons.Default.ArrowDropDown, label + " 선택")
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEachIndexed { index, name ->
                DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; onChoice(index) })
            }
        }
    }
}

private fun timeLabel(millis: Long): String = formatTrafficTimeKst(millis)
