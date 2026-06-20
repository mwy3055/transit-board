package com.hsk.transitboard

import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderRouteIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitStopRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SavedTransitPairMatchingTest {
    @Test
    fun `returns saved pair for exact route and stop combination`() {
        val saved = savedPair(id = 42L, route = route("104"), stop = stop("09168"))
        val candidate = candidatePair(route = route("104"), stop = stop("09168"))

        assertEquals(saved, findSavedTransitPair(listOf(saved), candidate))
    }

    @Test
    fun `does not match same route at a different stop`() {
        val saved = savedPair(id = 42L, route = route("104"), stop = stop("09168"))
        val candidate = candidatePair(route = route("104"), stop = stop("09169"))

        assertNull(findSavedTransitPair(listOf(saved), candidate))
    }

    @Test
    fun `does not match a different route at the same stop`() {
        val saved = savedPair(id = 42L, route = route("104"), stop = stop("09168"))
        val candidate = candidatePair(route = route("109"), stop = stop("09168"))

        assertNull(findSavedTransitPair(listOf(saved), candidate))
    }

    @Test
    fun `uses provider ids before display fallback keys`() {
        val saved = savedPair(
            id = 42L,
            route = route(number = "104", seoulBusRouteId = "100100009"),
            stop = stop(displayId = "09168", seoulArsId = "09168"),
        )
        val candidate = candidatePair(
            route = route(number = "104", seoulBusRouteId = "100100009"),
            stop = stop(displayId = "different-display-id", seoulArsId = "09168"),
        )

        assertEquals(saved, findSavedTransitPair(listOf(saved), candidate))
    }

    private fun savedPair(
        id: Long,
        route: TransitRouteRef,
        stop: TransitStopRef,
    ): SavedTransitRouteStopPair =
        SavedTransitRouteStopPair(
            id = id,
            stopCity = seoul,
            stop = stop,
            routeCity = seoul,
            route = route,
            sortOrder = 0,
            createdAtMillis = 0L,
            updatedAtMillis = 0L,
        )

    private fun candidatePair(
        route: TransitRouteRef,
        stop: TransitStopRef,
    ): TransitRouteStopPair =
        TransitRouteStopPair(
            stopCity = seoul,
            stop = stop,
            routeCity = seoul,
            route = route,
        )

    private fun route(
        number: String,
        seoulBusRouteId: String = "route-$number",
    ): TransitRouteRef =
        TransitRouteRef(
            routeNumber = RouteNumber(number),
            providerIds = ProviderRouteIds(seoulBusRouteId = seoulBusRouteId),
        )

    private fun stop(
        displayId: String,
        seoulArsId: String = displayId,
    ): TransitStopRef =
        TransitStopRef(
            displayId = displayId,
            displayName = "Stop $displayId",
            providerIds = ProviderStopIds(seoulArsId = seoulArsId),
        )

    private val seoul = TransitCity(
        displayName = "서울특별시",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )
}
