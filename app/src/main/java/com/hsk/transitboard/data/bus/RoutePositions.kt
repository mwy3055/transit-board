package com.hsk.transitboard.data.bus

// A stop can occur on both legs. Never infer an order from the filtered list index.
internal fun List<TransitStopCandidate>.inRouteOrder(): List<TransitStopCandidate> =
    if (all { it.routeOrder != null }) sortedBy { it.routeOrder } else this

internal data class RouteMarker(val count: Int, val atStop: Boolean?)

internal fun List<TransitStopCandidate>.routeMarkers(
    positions: List<RouteBusPosition>,
): Map<Int, RouteMarker> {
    val seen = mutableSetOf<String>()
    val markers = mutableMapOf<Int, RouteMarker>()
    for (position in positions) {
        val index = positionIndex(position) ?: continue
        val id = position.vehicleId?.takeUnless { it.isBlank() || it == "0" }
        if (id != null && !seen.add(id)) continue
        val old = markers[index]
        markers[index] = RouteMarker(
            count = (old?.count ?: 0) + 1,
            atStop = if (old == null || old.atStop == position.atStop) position.atStop else null,
        )
    }
    return markers.toSortedMap()
}

private fun List<TransitStopCandidate>.positionIndex(bus: RouteBusPosition): Int? {
    // Seoul sections end at a stop. Prefer a section ID over its ordinal, which may
    // refer to the start of the segment. A repeated section still needs the order.
    val sections = bus.sectionId?.let { id -> indices.filter { this[it].sectionId == id } }.orEmpty()
    if (sections.size == 1) return sections.single()
    if (bus.sectionId != null && sections.isEmpty() && any { it.sectionId != null }) return null

    val candidates = if (sections.isNotEmpty()) sections else indices.toList()
    val byId = bus.stopId?.let { id ->
        candidates.filter { i ->
            val ids = this[i].stop.providerIds
            id == ids.seoulStationId || id == ids.gbisStationId || id == ids.tagoNodeId
        }
    }
    if (byId?.size == 1) return byId.single()
    val order = bus.order?.takeIf { it > 0 } ?: return null
    return (byId ?: candidates).singleOrNull { this[it].routeOrder == order }
}
