package com.hsk.transitboard

import com.hsk.transitboard.data.bus.RouteBusPosition
import com.hsk.transitboard.data.bus.RouteMarker
import com.hsk.transitboard.data.bus.RoutePoint
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitStopCandidate
import com.hsk.transitboard.data.bus.TransitStopRef
import com.hsk.transitboard.data.bus.routeMarkers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RouteSeatLabelsTest {
    private val stops = (1..4).map {
        TransitStopCandidate(TransitCity("고양시"), TransitStopRef("s$it"), routeOrder = it)
    }

    @Test
    fun `same point counts unique buses and lists individual readings without summing or guessing`() {
        val markers = stops.routeMarkers(listOf(
            RouteBusPosition(1, "a", remainingSeats = 0),
            RouteBusPosition(1, "a", remainingSeats = 1),
            RouteBusPosition(1, "b", remainingSeats = 6),
            RouteBusPosition(1, "c"),
            RouteBusPosition(2, "d", sectionProgress = .75, remainingSeats = 9),
            RouteBusPosition(2, "e", sectionProgress = .75, remainingSeats = 2),
            RouteBusPosition(4, "f"),
            RouteBusPosition(4, "g"),
        ))
        assertEquals(listOf(3, 2, 2), markers.values.map { it.count })
        assertEquals(mapOf(
            RoutePoint(0) to listOf(0, 6, null),
            RoutePoint(0, .75) to listOf(9, 2),
        ), markers.seatLabelsInRows())
    }

    @Test
    fun `nearby icons stay separate across a stop and only their labels move to the rows`() {
        val markers = stops.routeMarkers(listOf(
            RouteBusPosition(3, "b", sectionProgress = .15, remainingSeats = 1),
            RouteBusPosition(2, "a", sectionProgress = .92, remainingSeats = 0),
            RouteBusPosition(4, "c", remainingSeats = 12),
        ))
        assertEquals(listOf(1, 1, 1), markers.values.map { it.count })
        assertEquals(mapOf(
            RoutePoint(0, .92) to listOf(0),
            RoutePoint(1, .15) to listOf(1),
        ), markers.seatLabelsInRows())
        assertEquals(RouteMarker(listOf(12), null), markers[RoutePoint(3)])
    }
}
