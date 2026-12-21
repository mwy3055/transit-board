package com.hsk.transitboard.traffic

internal const val BUS_ROAD_NOTICE_RADIUS_METERS = 120.0

internal data class BusRoadIncidentLocation(
    val leg: JourneyLeg,
    val stop: JourneyStop,
    val distanceMeters: Double,
)

internal fun busRoadIncidentLocation(
    incident: TrafficIncident,
    legs: List<JourneyLeg>,
): BusRoadIncidentLocation? {
    val point = incident.point ?: return null
    return legs.asSequence()
        .filter { it.mode == JourneyMode.BUS }
        .flatMap { leg ->
            leg.stops.asSequence().mapNotNull { stop ->
                stop.point?.let { BusRoadIncidentLocation(leg, stop, meters(point, it)) }
            }
        }
        .filter { it.distanceMeters <= BUS_ROAD_NOTICE_RADIUS_METERS }
        .minByOrNull { it.distanceMeters }
}

internal fun readableItsMessage(message: String): String =
    message.split("::").map(String::trim).filter(String::isNotEmpty).joinToString("\n")
