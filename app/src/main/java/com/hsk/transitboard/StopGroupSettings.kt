package com.hsk.transitboard

import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val ALL_STOPS_GROUP_ID = "all"

@Serializable
internal data class StopGroup(val id: String, val name: String, val stopKeys: Set<String>)

@Serializable
internal data class StopGroupSettings(
    val groups: List<StopGroup> = emptyList(),
    val defaultTabId: String = ALL_STOPS_GROUP_ID,
    val version: Int = 1,
    // Retained as the frozen fallback for settings saved before per-list ordering.
    val stopOrder: List<String> = emptyList(),
    val stopOrdersByTabId: Map<String, List<String>> = emptyMap(),
) {
    val tabIds: List<String> get() = listOf(ALL_STOPS_GROUP_ID) + groups.map { it.id }
    val effectiveDefaultTabId: String get() = defaultTabId.takeIf { it in tabIds } ?: ALL_STOPS_GROUP_ID
}

internal fun stopGroupNameError(name: String, groups: List<StopGroup>, editingId: String?): String? = when {
    name.isBlank() -> "그룹 이름을 입력해 주세요."
    name.trim().length > 20 -> "그룹 이름은 20자까지 입력할 수 있어요."
    name.trim() == "전체" -> "'전체'는 모든 정류장 보기용 이름이에요. 다른 이름을 입력해 주세요."
    groups.any { it.id != editingId && it.name == name.trim() } -> "이미 사용 중인 그룹 이름이에요."
    else -> null
}

internal fun StopGroupSettings.validate(): StopGroupSettings = apply {
    require(version == 1) { "Unsupported group settings version" }
    require(groups.map { it.id }.distinct().size == groups.size) { "Duplicate group ids" }
    require(stopOrder.all(String::isNotBlank)) { "Blank stop order key" }
    require(stopOrder.distinct().size == stopOrder.size) { "Duplicate stop order keys" }
    stopOrdersByTabId.forEach { (tabId, order) ->
        require(tabId.isNotBlank()) { "Blank stop order tab id" }
        require(order.all(String::isNotBlank)) { "Blank stop order key" }
        require(order.distinct().size == order.size) { "Duplicate stop order keys" }
    }
    groups.forEach {
        require(it.id.isNotBlank() && it.id != ALL_STOPS_GROUP_ID)
        require(it.name == it.name.trim())
        require(stopGroupNameError(it.name, groups, it.id) == null)
    }
}

internal object StopGroupSettingsCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(settings: StopGroupSettings): String = json.encodeToString(settings.validate())
    // Invalid stored data is reported, never silently replaced by an empty settings object.
    fun decode(value: String): StopGroupSettings = json.decodeFromString<StopGroupSettings>(value).validate()
}

internal fun pairsForStopGroup(
    pairs: List<SavedTransitRouteStopPair>, group: StopGroup?,
): List<SavedTransitRouteStopPair> = if (group == null) pairs else pairs.filter {
    savedStopIdentity(it.stopCity, it.stop).serialized in group.stopKeys
}
