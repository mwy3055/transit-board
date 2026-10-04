package com.hsk.transitboard

import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair

/** Explicit list orders override the legacy fallback without changing other lists. */
internal fun StopGroupSettings.stopOrderForTab(tabId: String): List<String> =
    stopOrdersByTabId[tabId] ?: stopOrder

/** Updates only the selected list, keeping legacy ordering and unavailable metadata intact. */
internal fun StopGroupSettings.withStopOrderForTab(
    tabId: String,
    draftOrder: List<String>,
    currentStopKeys: List<String>,
): StopGroupSettings {
    require(tabId.isNotBlank()) { "Blank stop order tab id" }
    return copy(
        stopOrdersByTabId = stopOrdersByTabId + (tabId to reconcileStopOrder(
            draftOrder = draftOrder,
            currentStopKeys = currentStopKeys,
            previousOrder = stopOrderForTab(tabId),
        )),
    )
}

/** Applies the saved base order before nearby stops are promoted in the arrival list. */
internal fun stopGroupsInOrder(
    groups: List<SavedStopGroup>,
    stopOrder: List<String>,
): List<SavedStopGroup> {
    if (stopOrder.isEmpty()) return groups

    val rankByKey = stopOrder.withIndex().associate { it.value to it.index }
    return groups.sortedBy { rankByKey[it.identity.serialized] ?: Int.MAX_VALUE }
}

/** Orders whole stops without editing route rows or their existing order within each stop. */
internal fun pairsInStopOrder(
    pairs: List<SavedTransitRouteStopPair>,
    stopOrder: List<String>,
): List<SavedTransitRouteStopPair> {
    if (stopOrder.isEmpty()) return pairs

    val pairsByStop = pairs.groupBy { savedStopIdentity(it.stopCity, it.stop).serialized }
    val orderedKeys = (stopOrder.filter { it in pairsByStop } + pairsByStop.keys).distinct()
    return orderedKeys.flatMap { pairsByStop.getValue(it) }
}

/** Keeps the edit, concurrent additions, and metadata for stops that are currently unavailable. */
internal fun reconcileStopOrder(
    draftOrder: List<String>,
    currentStopKeys: List<String>,
    previousOrder: List<String>,
): List<String> = (draftOrder + currentStopKeys + previousOrder).distinct()
