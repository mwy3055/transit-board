package com.hsk.transitboard

import com.hsk.transitboard.data.bus.GeoCoordinate
import com.hsk.transitboard.data.bus.ProviderCityIds
import com.hsk.transitboard.data.bus.ProviderRouteIds
import com.hsk.transitboard.data.bus.ProviderStopIds
import com.hsk.transitboard.data.bus.RouteNumber
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitCity
import com.hsk.transitboard.data.bus.TransitRouteRef
import com.hsk.transitboard.data.bus.TransitStopRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ArrivalNearestStopTest {
    @Test
    fun `haversine distance supports 999 1000 and 1001 meter boundaries`() {
        val origin = GeoCoordinate(latitude = 0.0, longitude = 0.0)

        listOf(999.0, 1_000.0, 1_001.0).forEach { expectedMeters ->
            val destination = coordinateMetersEastOfOrigin(expectedMeters)

            assertEquals(
                expectedMeters,
                haversineDistanceMeters(origin, destination),
                1e-6,
            )
        }
    }

    @Test
    fun `999 and 1000 meters are promoted but 1001 meters is not`() {
        val origin = GeoCoordinate(latitude = 0.0, longitude = 0.0)

        val withinBoundary = buildLocationAwareStopGroups(
            pairs = listOf(
                savedPair(
                    id = 1L,
                    stopId = "999",
                    sortOrder = 0,
                    stopLocation = coordinateMetersEastOfOrigin(999.0),
                ),
            ),
            currentLocation = origin,
        )
        val atBoundary = buildLocationAwareStopGroups(
            pairs = listOf(
                savedPair(
                    id = 2L,
                    stopId = "1000",
                    sortOrder = 0,
                    stopLocation = coordinateMetersEastOfOrigin(1_000.0),
                ),
            ),
            currentLocation = origin,
        )
        val outsideBoundary = buildLocationAwareStopGroups(
            pairs = listOf(
                savedPair(
                    id = 3L,
                    stopId = "1001",
                    sortOrder = 0,
                    stopLocation = coordinateMetersEastOfOrigin(1_001.0),
                ),
            ),
            currentLocation = origin,
        )

        assertEquals(1, withinBoundary.nearbyStops.size)
        assertEquals(1, atBoundary.nearbyStops.size)
        assertEquals(1_000.0, atBoundary.nearbyStops.single().distanceMeters, 1e-6)
        assertTrue(outsideBoundary.nearbyStops.isEmpty())
    }

    @Test
    fun `up to two nearby stops are promoted by distance without changing other stop or route order`() {
        val origin = GeoCoordinate(latitude = 0.0, longitude = 0.0)
        val pairs = listOf(
            savedPair(1L, "A", 0, coordinateMetersEastOfOrigin(700.0)),
            savedPair(2L, "A", 1, coordinateMetersEastOfOrigin(700.0)),
            savedPair(3L, "B", 2, coordinateMetersEastOfOrigin(100.0)),
            savedPair(4L, "B", 3, coordinateMetersEastOfOrigin(100.0)),
            savedPair(5L, "C", 4, coordinateMetersEastOfOrigin(500.0)),
        )

        val result = buildLocationAwareStopGroups(
            pairs = pairs,
            currentLocation = origin,
        )

        assertEquals(listOf("B", "C", "A"), result.groups.map { it.stop.displayId })
        assertEquals(listOf(3L, 4L), result.groups.first().pairs.map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), pairs.map { it.id })
        assertEquals(
            result.groups.take(2).map { it.identity },
            result.nearbyStops.map { it.identity },
        )
        assertEquals(100.0, result.nearbyStops[0].distanceMeters, 1e-6)
        assertEquals(500.0, result.nearbyStops[1].distanceMeters, 1e-6)
    }

    @Test
    fun `provisional and final locations can change promotion without changing persisted order`() {
        val pairs = listOf(
            savedPair(1L, "A", 0, GeoCoordinate(0.0, 0.0)),
            savedPair(2L, "B", 1, GeoCoordinate(0.0, 0.001)),
            savedPair(3L, "C", 2, GeoCoordinate(0.0, 0.002)),
        )

        val provisional = buildLocationAwareStopGroups(
            pairs = pairs,
            currentLocation = GeoCoordinate(0.0, 0.001),
        )
        val final = buildLocationAwareStopGroups(
            pairs = pairs,
            currentLocation = GeoCoordinate(0.0, 0.002),
        )

        assertEquals(listOf("B", "A", "C"), provisional.groups.map { it.stop.displayId })
        assertEquals(listOf("C", "B", "A"), final.groups.map { it.stop.displayId })
        assertEquals(listOf(1L, 2L, 3L), pairs.map { it.id })
    }

    @Test
    fun `missing coordinates on any stop group suppresses promotion`() {
        val pairs = listOf(
            savedPair(1L, "A", 0, coordinateMetersEastOfOrigin(700.0)),
            savedPair(2L, "B", 1, coordinateMetersEastOfOrigin(100.0)),
            savedPair(3L, "C", 2, null),
        )

        val result = buildLocationAwareStopGroups(
            pairs = pairs,
            currentLocation = GeoCoordinate(latitude = 0.0, longitude = 0.0),
        )

        assertTrue(result.nearbyStops.isEmpty())
        assertEquals(listOf("A", "B", "C"), result.groups.map { it.stop.displayId })
    }

    @Test
    fun `one located route is enough to locate its shared stop group`() {
        val pairs = listOf(
            savedPair(1L, "A", 0, null),
            savedPair(2L, "A", 1, coordinateMetersEastOfOrigin(100.0)),
        )

        val result = buildLocationAwareStopGroups(
            pairs = pairs,
            currentLocation = GeoCoordinate(latitude = 0.0, longitude = 0.0),
        )

        assertEquals(1, result.nearbyStops.size)
        assertEquals(listOf(1L, 2L), result.groups.single().pairs.map { it.id })
    }

    @Test
    fun `provider stop identity groups routes despite display metadata differences`() {
        val first = savedPair(
            id = 1L,
            stopId = "display-a",
            sortOrder = 0,
            stopLocation = coordinateMetersEastOfOrigin(100.0),
            providerStopId = "stable-stop",
            stopName = "첫 이름",
        )
        val second = savedPair(
            id = 2L,
            stopId = "display-b",
            sortOrder = 1,
            stopLocation = coordinateMetersEastOfOrigin(100.0),
            providerStopId = "stable-stop",
            stopName = "바뀐 이름",
        )

        val groups = listOf(first, second).toSavedStopGroups()

        assertEquals(1, groups.size)
        assertEquals(listOf(1L, 2L), groups.single().pairs.map { it.id })
        assertEquals("seoul-ars:stable-stop", groups.single().identity.stopKey)
    }

    @Test
    fun `provider stop identity remains stable when city metadata changes`() {
        val first = savedPair(
            id = 1L,
            stopId = "display-a",
            sortOrder = 0,
            stopLocation = coordinateMetersEastOfOrigin(100.0),
            providerStopId = "stable-stop",
        )
        val second = savedPair(
            id = 2L,
            stopId = "display-b",
            sortOrder = 1,
            stopLocation = coordinateMetersEastOfOrigin(100.0),
            providerStopId = "stable-stop",
        ).copy(
            stopCity = TransitCity(
                displayName = "Changed city",
                normalizedName = "changed-city",
                providerIds = ProviderCityIds(gbisAreaId = "changed-area"),
            ),
        )

        val groups = listOf(first, second).toSavedStopGroups()

        assertEquals(1, groups.size)
        assertEquals(listOf(1L, 2L), groups.single().pairs.map { it.id })
    }

    @Test
    fun `Seoul stop identity remains stable when station id is enriched`() {
        val arsOnly = savedPair(
            id = 1L,
            stopId = "09168",
            sortOrder = 0,
            stopLocation = coordinateMetersEastOfOrigin(100.0),
        )
        val enriched = savedPair(
            id = 2L,
            stopId = "09168",
            sortOrder = 1,
            stopLocation = coordinateMetersEastOfOrigin(100.0),
        ).copy(
            stop = arsOnly.stop.copy(
                providerIds = ProviderStopIds(
                    seoulArsId = "09168",
                    seoulStationId = "station-09168",
                ),
            ),
        )

        val groups = listOf(arsOnly, enriched).toSavedStopGroups()

        assertEquals(1, groups.size)
        assertEquals("seoul-ars:09168", groups.single().identity.stopKey)
    }

    @Test
    fun `equal distance keeps the earlier persisted stop first`() {
        val pairs = listOf(
            savedPair(1L, "WEST", 0, GeoCoordinate(0.0, -0.001)),
            savedPair(2L, "EAST", 1, GeoCoordinate(0.0, 0.001)),
        )

        val result = buildLocationAwareStopGroups(
            pairs = pairs,
            currentLocation = GeoCoordinate(latitude = 0.0, longitude = 0.0),
        )

        assertEquals("WEST", result.groups.first().stop.displayId)
        assertEquals(
            result.groups.map { it.identity },
            result.nearbyStops.map { it.identity },
        )
    }

    @Test
    fun `no user location keeps persisted stop order and skips promotion`() {
        val pairs = listOf(
            savedPair(1L, "A", 0, coordinateMetersEastOfOrigin(900.0)),
            savedPair(2L, "B", 1, coordinateMetersEastOfOrigin(100.0)),
        )

        val result = buildLocationAwareStopGroups(
            pairs = pairs,
            currentLocation = null,
        )

        assertTrue(result.nearbyStops.isEmpty())
        assertEquals(listOf("A", "B"), result.groups.map { it.stop.displayId })
    }

    @Test
    fun `nearby labels and last known status use accessible Korean wording`() {
        assertEquals("가장 가까움 · 약 1000 m", nearbyStopLabel(rank = 1, distanceMeters = 999.6))
        assertEquals("두 번째로 가까움 · 약 500 m", nearbyStopLabel(rank = 2, distanceMeters = 500.4))
        assertTrue(
            ArrivalLocationUiState.LastKnown
                .statusTextOrNull()
                .orEmpty()
                .contains("마지막 위치 기준"),
        )
        assertEquals(
            "정확한 위치 허용",
            ArrivalLocationUiState.PrecisePermissionRequired.actionLabelOrNull(),
        )
        assertFalse(ArrivalLocationUiState.Current.statusTextOrNull().isNullOrBlank())
    }

    private fun savedPair(
        id: Long,
        stopId: String,
        sortOrder: Int,
        stopLocation: GeoCoordinate?,
        providerStopId: String = stopId,
        stopName: String = "정류장 $stopId",
    ): SavedTransitRouteStopPair =
        SavedTransitRouteStopPair(
            id = id,
            stopCity = city,
            stop = TransitStopRef(
                displayId = stopId,
                displayName = stopName,
                providerIds = ProviderStopIds(seoulArsId = providerStopId),
            ),
            routeCity = city,
            route = TransitRouteRef(
                routeNumber = RouteNumber("route-$id"),
                providerIds = ProviderRouteIds(seoulBusRouteId = "route-$id"),
            ),
            sortOrder = sortOrder,
            createdAtMillis = 1_000L + id,
            updatedAtMillis = 1_000L + id,
            stopLocation = stopLocation,
        )

    private fun coordinateMetersEastOfOrigin(distanceMeters: Double): GeoCoordinate =
        GeoCoordinate(
            latitude = 0.0,
            longitude = Math.toDegrees(distanceMeters / EARTH_RADIUS_METERS_FOR_TEST),
        )

    private companion object {
        const val EARTH_RADIUS_METERS_FOR_TEST = 6_371_000.0

        val city = TransitCity(
            displayName = "서울특별시",
            normalizedName = "seoul",
            providerIds = ProviderCityIds(isSeoul = true),
        )
    }
}
