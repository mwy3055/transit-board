package com.hsk.transitboard

import androidx.compose.ui.graphics.Color
import com.hsk.transitboard.data.bus.ApproachingBus
import com.hsk.transitboard.data.bus.BusApproachPositions
import com.hsk.transitboard.data.bus.BusDataProvider
import com.hsk.transitboard.data.bus.BusRouteArrival
import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderRouteIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitRouteType
import com.hsk.transitboard.data.bus.TransitStopRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RouteBadgeColorResolverTest {
    @Test
    fun `uses Seoul route type colors`() {
        assertEquals(
            RouteBadgeColors(container = Color(0xFF1E5AA8), content = Color.White),
            resolveRouteBadgeColors(seoulRoute(number = "104", routeTypeCode = "3")),
        )
        assertEquals(
            RouteBadgeColors(container = Color(0xFF2E7D32), content = Color.White),
            resolveRouteBadgeColors(seoulRoute(number = "7016", routeTypeCode = "4")),
        )
        assertEquals(
            RouteBadgeColors(container = Color(0xFFF9A825), content = Color(0xFF212121)),
            resolveRouteBadgeColors(seoulRoute(number = "01", routeTypeCode = "5")),
        )
        assertEquals(
            RouteBadgeColors(container = Color(0xFFC62828), content = Color.White),
            resolveRouteBadgeColors(seoulRoute(number = "9401", routeTypeCode = "6")),
        )
    }

    @Test
    fun `night route number wins over Seoul route type`() {
        assertEquals(
            RouteBadgeColors(container = Color(0xFF1B2A57), content = Color.White),
            resolveRouteBadgeColors(seoulRoute(number = "N16", routeTypeCode = "3")),
        )
    }

    @Test
    fun `infers Seoul airport route color when route type is missing`() {
        assertEquals(
            RouteBadgeColors(container = Color(0xFF00838F), content = Color.White),
            resolveRouteBadgeColors(seoulRoute(number = "6104", routeTypeCode = null)),
        )
    }

    @Test
    fun `infers ordinary four digit Seoul routes as branch when route type is missing`() {
        assertEquals(
            RouteBadgeColors(container = Color(0xFF2E7D32), content = Color.White),
            resolveRouteBadgeColors(seoulRoute(number = "7016", routeTypeCode = null)),
        )
    }

    @Test
    fun `falls back to arrival vehicle route type`() {
        val route = seoulRoute(number = "104", routeTypeCode = null)
        val arrival = BusRouteArrival.Loaded(
            route = route,
            positions = BusApproachPositions(
                provider = BusDataProvider.SEOUL,
                city = seoul,
                routeNumber = route.routeNumber,
                stop = stop,
                providerRouteId = "100100009",
                targetStopOrder = 10,
                vehicles = listOf(
                    ApproachingBus(
                        vehicleId = "vehicle-1",
                        plateNumber = null,
                        currentStopId = "09167",
                        currentStopName = "Previous Stop",
                        currentStopOrder = 9,
                        stopsAway = 1,
                        latitude = null,
                        longitude = null,
                        routeType = "3",
                    ),
                ),
                fetchedAtMillis = 0L,
            ),
        )

        assertEquals(
            RouteBadgeColors(container = Color(0xFF1E5AA8), content = Color.White),
            resolveRouteBadgeColors(route = route, arrival = arrival),
        )
    }

    @Test
    fun `unknown route type uses neutral gray`() {
        assertEquals(
            RouteBadgeColors(container = Color(0xFF6B7280), content = Color.White),
            resolveRouteBadgeColors(TransitRouteRef(routeNumber = RouteNumber("X"))),
        )
    }

    private fun seoulRoute(
        number: String,
        routeTypeCode: String?,
    ): TransitRouteRef =
        TransitRouteRef(
            routeNumber = RouteNumber(number),
            providerIds = ProviderRouteIds(seoulBusRouteId = "route-$number"),
            routeType = routeTypeCode?.let { code ->
                TransitRouteType(
                    provider = BusDataProvider.SEOUL,
                    code = code,
                )
            },
        )

    private val seoul = TransitCity(
        displayName = "Seoul",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )

    private val stop = TransitStopRef(
        displayId = "09168",
        displayName = "Samyang",
        providerIds = ProviderStopIds(seoulArsId = "09168"),
    )
}
