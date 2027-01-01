package com.hsk.transitboard.data.bus

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

// A stop can occur on both legs. Never infer an order from the filtered list index.
internal fun List<TransitStopCandidate>.inRouteOrder(): List<TransitStopCandidate> =
    if (all { it.routeOrder != null }) sortedBy { it.routeOrder } else this

// Zero is the stop itself. A positive fraction is on the way to the next list item.
// This is also the grouping key. Preserve full precision until screen placement.
internal data class RoutePoint(val index: Int, val fraction: Double = 0.0)

internal data class RouteMarker(val remainingSeats: List<Int?>, val atStop: Boolean?) {
    constructor(count: Int, atStop: Boolean?) : this(List(count) { null }, atStop)

    val count: Int get() = remainingSeats.size
}

internal fun List<TransitStopCandidate>.routeMarkers(
    positions: List<RouteBusPosition>,
): Map<RoutePoint, RouteMarker> {
    val seen = mutableSetOf<String>()
    val markers = sortedMapOf<RoutePoint, RouteMarker>(compareBy({ it.index }, { it.fraction }))
    for (position in positions) {
        val index = positionIndex(position) ?: continue
        val id = position.vehicleId?.takeUnless { it.isBlank() || it == "0" }
        if (id != null && !seen.add(id)) continue
        val point = routePoint(index, position)
        val old = markers[point]
        markers[point] = RouteMarker(
            remainingSeats = old?.remainingSeats.orEmpty() + position.remainingSeats,
            atStop = if (old == null || old.atStop == position.atStop) position.atStop else null,
        )
    }
    return markers
}

private fun List<TransitStopCandidate>.routePoint(index: Int, bus: RouteBusPosition): RoutePoint {
    val stop = RoutePoint(index)
    if (bus.atStop == true || bus.fromArrival) return stop

    // A provider can omit stops. A distance for one section cannot span several.
    val progress = bus.sectionProgress?.takeIf { it in 0.0..1.0 }
    if (progress != null && hasSection(index - 1)) {
        return when {
            progress == 0.0 -> RoutePoint(index - 1)
            progress == 1.0 -> stop
            else -> RoutePoint(index - 1, progress)
        }
    }

    val gps = bus.vehicleLocation ?: return stop
    val incoming = project(gps, index - 1)
    // Seoul identifies the incoming section. A GBIS/TAGO station can be on
    // either side of the bus, so only compare the two legs of this specific visit.
    if (bus.sectionId != null || bus.atStop == false) return incoming?.point ?: stop
    val outgoing = project(gps, index)
    return when {
        incoming == null -> outgoing?.point ?: stop
        outgoing == null -> incoming.point
        // A sub-metre difference cannot distinguish overlapping legs at a turnaround.
        abs(incoming.errorMeters - outgoing.errorMeters) < 1.0 -> stop
        incoming.errorMeters < outgoing.errorMeters -> incoming.point
        else -> outgoing.point
    }
}

private fun List<TransitStopCandidate>.hasSection(start: Int): Boolean {
    if (start !in 0 until lastIndex) return false
    val from = this[start].routeOrder
    val to = this[start + 1].routeOrder
    return from == null || to == null || to == from + 1
}

private data class Projection(val point: RoutePoint, val errorMeters: Double)

private fun List<TransitStopCandidate>.project(gps: GeoCoordinate, start: Int): Projection? {
    if (!hasSection(start)) return null
    val from = this[start].stopLocation ?: return null
    val to = this[start + 1].stopLocation ?: return null
    // Local planar projection in metres. Do not extrapolate past a stop or
    // map a distant GPS fix onto an unrelated stretch of the route.
    val scaleY = 111_195.0
    val scaleX = scaleY * cos(Math.toRadians((from.latitude + to.latitude) / 2))
    val dx = (to.longitude - from.longitude) * scaleX
    val dy = (to.latitude - from.latitude) * scaleY
    val length = hypot(dx, dy)
    if (length < 1.0) return null
    val x = (gps.longitude - from.longitude) * scaleX
    val y = (gps.latitude - from.latitude) * scaleY
    val fraction = (x * dx + y * dy) / (dx * dx + dy * dy)
    if (fraction <= 0.0 || fraction >= 1.0) return null
    val error = abs(x * dy - y * dx) / length
    if (error > minOf(length / 2, 100.0)) return null
    return Projection(RoutePoint(start, fraction), error)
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
