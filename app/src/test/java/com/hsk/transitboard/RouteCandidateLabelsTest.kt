package com.hsk.transitboard

import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitRouteRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RouteCandidateLabelsTest {
    @Test
    fun `omits city when route numbers are unique`() {
        assertEquals(
            listOf("104", "109"),
            routeCandidateLabels(
                listOf(
                    route(number = "104", city = seoul),
                    route(number = "109", city = seoul),
                ),
            ),
        )
    }

    @Test
    fun `adds city when same route number appears in different cities`() {
        assertEquals(
            listOf("10 (서울특별시)", "10 (경기)"),
            routeCandidateLabels(
                listOf(
                    route(number = "10", city = seoul),
                    route(number = "10", city = gyeonggi),
                ),
            ),
        )
    }

    @Test
    fun `omits city when duplicate route number is from the same city`() {
        assertEquals(
            listOf("10", "10"),
            routeCandidateLabels(
                listOf(
                    route(number = "10", city = seoul),
                    route(number = "10", city = seoul),
                ),
            ),
        )
    }

    @Test
    fun `uses route number instead of provider display name`() {
        assertEquals(
            listOf("10"),
            routeCandidateLabels(
                listOf(
                    route(number = "10", city = seoul, displayName = "10 (Some Terminal)"),
                ),
            ),
        )
    }

    @Test
    fun `removes registration region suffix when route number is unique`() {
        assertEquals(
            listOf("5007", "5500-2(예약)", "5500-2", "8100(예약)", "8100"),
            routeCandidateLabels(
                listOf(
                    route(number = "5007용인", city = seoul),
                    route(number = "5500-2(예약)용인", city = seoul),
                    route(number = "5500-2광주", city = seoul),
                    route(number = "8100(예약)용인", city = seoul),
                    route(number = "8100광주", city = seoul),
                ),
            ),
        )
    }

    @Test
    fun `adds parsed registration region when same route number appears in different regions`() {
        assertEquals(
            listOf("10 (용인)", "10 (광주)"),
            routeCandidateLabels(
                listOf(
                    route(number = "10용인", city = seoul),
                    route(number = "10광주", city = seoul),
                ),
            ),
        )
    }

    @Test
    fun `route display number removes registration region suffix`() {
        assertEquals("4101", routeDisplayNumber("4101용인"))
        assertEquals("M4108(예약)", routeDisplayNumber("M4108(예약)화성"))
        assertEquals("5005(거점)", routeDisplayNumber("5005(거점)용인"))
    }

    @Test
    fun `route display text shows only destination from route section`() {
        assertEquals(
            listOf(RouteCandidateDisplayText(label = "End", secondary = seoul.displayName)),
            routeCandidateDisplayTexts(
                listOf(
                    route(number = "104", city = seoul, displayName = "104 (Start -> End)"),
                ),
            ),
        )
    }

    @Test
    fun `route search result text shows full route section`() {
        assertEquals(
            listOf(RouteCandidateDisplayText(label = "Start ↔ End", secondary = seoul.displayName)),
            routeSearchResultDisplayTexts(
                listOf(
                    route(number = "104", city = seoul, displayName = "104 (Start -> End)"),
                ),
            ),
        )
    }

    @Test
    fun `route search result text falls back to city when section is missing`() {
        assertEquals(
            listOf(RouteCandidateDisplayText(label = seoul.displayName, secondary = null)),
            routeSearchResultDisplayTexts(
                listOf(
                    route(number = "104", city = seoul, displayName = "104\uBC88"),
                ),
            ),
        )
    }

    @Test
    fun `route display text shows single destination without direction suffix`() {
        assertEquals(
            listOf(RouteCandidateDisplayText(label = "Terminal", secondary = seoul.displayName)),
            routeCandidateDisplayTexts(
                listOf(
                    route(number = "104", city = seoul, displayName = "104 (Terminal)"),
                ),
            ),
        )
    }

    @Test
    fun `route display text falls back to city when destination is missing`() {
        assertEquals(
            listOf(RouteCandidateDisplayText(label = seoul.displayName, secondary = null)),
            routeCandidateDisplayTexts(
                listOf(
                    route(number = "104", city = seoul, displayName = "104번"),
                ),
            ),
        )
    }

    @Test
    fun `route picker header uses parsed route number registration region and full section`() {
        assertEquals(
            RoutePickerHeaderText(
                routeNumber = "4104",
                region = "\uC6A9\uC778",
                routeSummary = "Start ↔ End",
            ),
            routePickerHeaderText(
                route(
                    number = "4104\uC6A9\uC778",
                    city = gyeonggi,
                    displayName = "4104\uC6A9\uC778 (Start -> End)",
                ),
            ),
        )
    }

    @Test
    fun `route picker header falls back to city and keeps single destination`() {
        assertEquals(
            RoutePickerHeaderText(
                routeNumber = "104",
                region = seoul.displayName,
                routeSummary = "Terminal",
            ),
            routePickerHeaderText(
                route(number = "104", city = seoul, displayName = "104 (Terminal)"),
            ),
        )
    }

    private fun route(
        number: String,
        city: TransitCity,
        displayName: String = "$number (${city.displayName})",
    ): TransitRouteCandidate =
        TransitRouteCandidate(
            city = city,
            route = TransitRouteRef(
                routeNumber = RouteNumber(number),
            ),
            displayName = displayName,
        )

    private val seoul = TransitCity(
        displayName = "서울특별시",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )

    private val gyeonggi = TransitCity(
        displayName = "경기",
        normalizedName = "gyeonggi",
        providerIds = ProviderCityIds(gbisAreaId = "200000000"),
    )
}
