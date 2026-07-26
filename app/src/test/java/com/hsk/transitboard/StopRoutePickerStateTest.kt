package com.hsk.transitboard

import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.StopRouteArrivalPreview
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteAtStop
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitStopCandidate
import com.hsk.transitboard.data.bus.TransitStopRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StopRoutePickerStateTest {
    @Test
    fun `opening a stop picker immediately creates a loading state`() {
        val state = loadingStopRoutePickerState(requestId = 1, stop = stop)

        assertEquals(stop, state.stop)
        assertTrue(state.isLoading)
        assertEquals(emptyList<TransitRouteAtStop>(), state.routeOptions)
        assertNull(state.loadErrorMessage)
    }

    @Test
    fun `current request replaces loading state with routes`() {
        val loading = loadingStopRoutePickerState(requestId = 1, stop = stop)
        val routeOptions = listOf(routeOption("104"), routeOption("109"))

        val loaded = loading.withLoadedRouteOptions(
            requestId = 1,
            routeOptions = routeOptions,
        )

        assertEquals(routeOptions, loaded?.routeOptions)
        assertFalse(loaded!!.isLoading)
        assertNull(loaded.loadErrorMessage)
    }

    @Test
    fun `late response cannot replace a newer picker request`() {
        val newer = loadingStopRoutePickerState(requestId = 2, stop = stop)

        val unchanged = newer.withLoadedRouteOptions(
            requestId = 1,
            routeOptions = listOf(routeOption("104")),
        )

        assertSame(newer, unchanged)
    }

    @Test
    fun `late failure cannot replace a newer picker request`() {
        val newer = loadingStopRoutePickerState(requestId = 2, stop = stop)

        val unchanged = newer.withRouteLoadFailure(
            requestId = 1,
            message = "이전 요청 실패",
        )

        assertSame(newer, unchanged)
    }

    @Test
    fun `closing a loading picker prevents a late response from reopening it`() {
        val closed: StopRoutePickerState? = null

        assertNull(
            closed.withLoadedRouteOptions(
                requestId = 1,
                routeOptions = listOf(routeOption("104")),
            ),
        )
    }

    @Test
    fun `route load failure keeps the picker open with an error`() {
        val loading = loadingStopRoutePickerState(requestId = 1, stop = stop)

        val failed = loading.withRouteLoadFailure(
            requestId = 1,
            message = "노선을 불러오지 못했습니다.",
        )

        assertEquals(stop, failed?.stop)
        assertFalse(failed!!.isLoading)
        assertEquals(emptyList<TransitRouteAtStop>(), failed.routeOptions)
        assertEquals("노선을 불러오지 못했습니다.", failed.loadErrorMessage)
    }

    @Test
    fun `arrival preview replaces registration region with the earliest arrival`() {
        val preview = StopRouteArrivalPreview(
            primaryMessage = "3분 후",
            secondaryMessage = "11분 후",
        )

        assertEquals(
            "3분 후",
            preview.toStopRoutePickerArrivalText(),
        )
        assertEquals(
            RouteCandidateDisplayText(
                label = "서울역버스환승센터",
                secondary = "3분 후",
            ),
            RouteCandidateDisplayText(
                label = "서울역버스환승센터",
                secondary = "용인",
            ).withStopRouteArrivalPreview(preview),
        )
    }

    @Test
    fun `arrival preview shows a single available arrival`() {
        assertEquals(
            "곧 도착",
            StopRouteArrivalPreview(primaryMessage = "곧 도착")
                .toStopRoutePickerArrivalText(),
        )
        assertEquals(
            "7분 후",
            StopRouteArrivalPreview(secondaryMessage = "7분 후")
                .toStopRoutePickerArrivalText(),
        )
    }

    @Test
    fun `missing arrival preview never falls back to registration region`() {
        assertEquals("도착 정보 없음", null.toStopRoutePickerArrivalText())
        assertEquals(
            "도착 정보 없음",
            StopRouteArrivalPreview(
                primaryMessage = " ",
                secondaryMessage = "",
            ).toStopRoutePickerArrivalText(),
        )
    }

    private fun routeOption(
        number: String,
        arrivalPreview: StopRouteArrivalPreview? = null,
    ): TransitRouteAtStop =
        TransitRouteAtStop(
            route = route(number),
            arrivalPreview = arrivalPreview,
        )

    private fun route(number: String): TransitRouteCandidate =
        TransitRouteCandidate(
            city = city,
            route = TransitRouteRef(routeNumber = RouteNumber(number)),
        )

    private val city = TransitCity(
        displayName = "서울특별시",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )

    private val stop = TransitStopCandidate(
        city = city,
        stop = TransitStopRef(
            displayId = "09168",
            displayName = "삼양동사거리",
            providerIds = ProviderStopIds(seoulArsId = "09168"),
        ),
    )
}
