package com.hsk.transitboard.data.bus

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class SavedTransitPairRepositoryTest {
    @Test
    fun `round trip preserves stop city and route city independently`() {
        val pair = TransitRouteStopPair(
            stopCity = seoul,
            stop = seoulStop,
            routeCity = gyeonggi,
            route = route(number = "10", gbisRouteId = "234000010"),
            stopLocation = GeoCoordinate(latitude = 37.6265, longitude = 127.0184),
        )

        val saved = pair.toSavedTransitPairEntity(
            sortOrder = 3,
            createdAtMillis = 100L,
            updatedAtMillis = 200L,
        ).copy(id = 42L).toDomain()

        assertEquals(42L, saved.id)
        assertEquals(seoul, saved.stopCity)
        assertEquals(gyeonggi, saved.routeCity)
        assertEquals(seoulStop, saved.stop)
        assertEquals(pair.route, saved.route)
        assertEquals(pair.stopLocation, saved.stopLocation)
        assertEquals(pair, saved.pair)
    }

    @Test
    fun `round trip preserves route type`() {
        val routeType = TransitRouteType(
            provider = BusDataProvider.SEOUL,
            code = "3",
            name = "간선",
        )
        val pair = TransitRouteStopPair(
            stopCity = seoul,
            stop = seoulStop,
            routeCity = seoul,
            route = route(
                number = "104",
                seoulBusRouteId = "100100009",
                routeType = routeType,
            ),
        )

        val saved = pair.toSavedTransitPairEntity(
            sortOrder = 3,
            createdAtMillis = 100L,
            updatedAtMillis = 200L,
        ).copy(id = 42L).toDomain()

        assertEquals(routeType, saved.route.routeType)
        assertEquals(pair, saved.pair)
    }

    @Test
    fun `stores same route number at same stop when route cities differ`() = runTest {
        val repository = DefaultSavedTransitPairRepository(
            dao = FakeSavedTransitPairDao(),
            nowMillis = { 1000L },
        )

        repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = seoulStop,
                routeCity = seoul,
                route = route(number = "10"),
            ),
        )
        repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = seoulStop,
                routeCity = gyeonggi,
                route = route(number = "10"),
            ),
        )

        val saved = repository.observePairs().first()

        assertEquals(2, saved.size)
        assertEquals(listOf("Seoul", "Gyeonggi"), saved.map { it.routeCity.displayName })
        assertNotEquals(
            saved[0].pair.toSavedTransitPairKeys().routeKey,
            saved[1].pair.toSavedTransitPairKeys().routeKey,
        )
    }

    @Test
    fun `keeps one row when saving the same stop and route twice`() = runTest {
        var time = 1000L
        val repository = DefaultSavedTransitPairRepository(
            dao = FakeSavedTransitPairDao(),
            nowMillis = { time },
        )
        val pair = TransitRouteStopPair(
            stopCity = seoul,
            stop = seoulStop,
            routeCity = seoul,
            route = route(number = "104", seoulBusRouteId = "100100009"),
        )
        val stopLocation = GeoCoordinate(latitude = 37.6265, longitude = 127.0184)

        val firstId = repository.upsertPair(pair.copy(stopLocation = stopLocation))
        time = 2000L
        val secondId = repository.upsertPair(pair)

        val saved = repository.observePairs().first()

        assertEquals(firstId, secondId)
        assertEquals(1, saved.size)
        assertEquals(0, saved.single().sortOrder)
        assertEquals(1000L, saved.single().createdAtMillis)
        assertEquals(2000L, saved.single().updatedAtMillis)
        assertEquals(stopLocation, saved.single().stopLocation)
    }

    @Test
    fun `saving coordinates updates every route at the same stop`() = runTest {
        var time = 1000L
        val repository = DefaultSavedTransitPairRepository(
            dao = FakeSavedTransitPairDao(),
            nowMillis = { time },
        )
        val first = TransitRouteStopPair(
            stopCity = seoul,
            stop = seoulStop,
            routeCity = seoul,
            route = route(number = "104", seoulBusRouteId = "100100009"),
        )
        val second = first.copy(
            route = route(number = "109", seoulBusRouteId = "100100014"),
        )
        val otherStop = first.copy(
            stop = seoulStop.copy(
                displayId = "09169",
                providerIds = ProviderStopIds(
                    seoulArsId = "09169",
                    seoulStationId = "900000169",
                ),
            ),
            route = route(number = "152", seoulBusRouteId = "100100031"),
        )
        repository.upsertPair(first)
        repository.upsertPair(second)
        repository.upsertPair(otherStop)

        time = 2000L
        val stopLocation = GeoCoordinate(latitude = 37.6265, longitude = 127.0184)
        repository.upsertPair(first.copy(stopLocation = stopLocation))

        val saved = repository.observePairs().first()

        assertEquals(listOf(stopLocation, stopLocation, null), saved.map { it.stopLocation })
        assertEquals(listOf(2000L, 2000L, 1000L), saved.map { it.updatedAtMillis })
    }

    @Test
    fun `enriched Seoul station id reuses an ars-only saved pair`() = runTest {
        val repository = DefaultSavedTransitPairRepository(
            dao = FakeSavedTransitPairDao(),
            nowMillis = { 1000L },
        )
        val arsOnlyStop = seoulStop.copy(
            providerIds = ProviderStopIds(seoulArsId = "09168"),
        )
        val route = route(number = "104", seoulBusRouteId = "100100009")
        val originalId = repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = arsOnlyStop,
                routeCity = seoul,
                route = route,
            ),
        )
        val stopLocation = GeoCoordinate(latitude = 37.6265, longitude = 127.0184)

        val enrichedId = repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = seoulStop,
                routeCity = seoul,
                route = route,
                stopLocation = stopLocation,
            ),
        )

        val saved = repository.observePairs().first()
        assertEquals(originalId, enrichedId)
        assertEquals(1, saved.size)
        assertEquals(stopLocation, saved.single().stopLocation)
    }

    @Test
    fun `ars-only stop reuses a saved pair that already has a Seoul station id`() = runTest {
        val repository = DefaultSavedTransitPairRepository(
            dao = FakeSavedTransitPairDao(),
            nowMillis = { 1000L },
        )
        val route = route(number = "104", seoulBusRouteId = "100100009")
        val originalId = repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = seoulStop,
                routeCity = seoul,
                route = route,
            ),
        )
        val arsOnlyStop = seoulStop.copy(
            providerIds = ProviderStopIds(seoulArsId = "09168"),
        )
        val stopLocation = GeoCoordinate(latitude = 37.6265, longitude = 127.0184)

        val arsOnlyId = repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = arsOnlyStop,
                routeCity = seoul,
                route = route,
                stopLocation = stopLocation,
            ),
        )

        val saved = repository.observePairs().first()
        assertEquals(originalId, arsOnlyId)
        assertEquals(1, saved.size)
        assertEquals(stopLocation, saved.single().stopLocation)
    }

    @Test
    fun `updates coordinates by canonical stop identity`() = runTest {
        val repository = DefaultSavedTransitPairRepository(
            dao = FakeSavedTransitPairDao(),
            nowMillis = { 2000L },
        )
        repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = seoulStop,
                routeCity = seoul,
                route = route(number = "104"),
            ),
        )
        val stopLocation = GeoCoordinate(latitude = 37.6265, longitude = 127.0184)

        repository.updateStopLocation(
            stopCity = seoul,
            stop = seoulStop,
            stopLocation = stopLocation,
        )

        assertEquals(stopLocation, repository.observePairs().first().single().stopLocation)
    }

    @Test
    fun `reorders rows by assigning existing sort order slots to the new order`() = runTest {
        var time = 1000L
        val repository = DefaultSavedTransitPairRepository(
            dao = FakeSavedTransitPairDao(),
            nowMillis = { time },
        )

        repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = seoulStop,
                routeCity = seoul,
                route = route(number = "104"),
            ),
        )
        repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = seoulStop,
                routeCity = seoul,
                route = route(number = "109"),
            ),
        )
        repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = seoulStop,
                routeCity = seoul,
                route = route(number = "152"),
            ),
        )
        val original = repository.observePairs().first()

        time = 2000L
        repository.reorderPairs(
            listOf(
                original[2],
                original[0],
                original[1],
            ),
        )

        val saved = repository.observePairs().first()

        assertEquals(listOf("152", "104", "109"), saved.map { it.route.routeNumber.value })
        assertEquals(listOf(0, 1, 2), saved.map { it.sortOrder })
        assertEquals(listOf(2000L, 2000L, 2000L), saved.map { it.updatedAtMillis })
    }

    @Test
    fun `reorders using current stored sort order when given stale pairs`() = runTest {
        var time = 1000L
        val repository = DefaultSavedTransitPairRepository(
            dao = FakeSavedTransitPairDao(),
            nowMillis = { time },
        )

        repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = seoulStop,
                routeCity = seoul,
                route = route(number = "109"),
            ),
        )
        repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = seoulStop,
                routeCity = seoul,
                route = route(number = "121"),
            ),
        )
        val original = repository.observePairs().first()

        time = 2000L
        repository.reorderPairs(listOf(original[1], original[0]))
        assertEquals(
            listOf("121", "109"),
            repository.observePairs().first().map { it.route.routeNumber.value },
        )

        time = 3000L
        repository.reorderPairs(original)

        val restored = repository.observePairs().first()

        assertEquals(listOf("109", "121"), restored.map { it.route.routeNumber.value })
        assertEquals(listOf(0, 1), restored.map { it.sortOrder })
        assertEquals(listOf(3000L, 3000L), restored.map { it.updatedAtMillis })
    }

    @Test
    fun `uses provider route id before route city fallback key`() {
        val fallbackRoute = TransitRouteStopPair(
            stopCity = seoul,
            stop = seoulStop,
            routeCity = seoul,
            route = route(number = "10"),
        ).toSavedTransitPairKeys()
        val providerRoute = TransitRouteStopPair(
            stopCity = seoul,
            stop = seoulStop,
            routeCity = gyeonggi,
            route = route(number = "10", gbisRouteId = "234000010"),
        ).toSavedTransitPairKeys()

        assertEquals("seoul:route-number:10", fallbackRoute.routeKey)
        assertEquals("gbis:234000010", providerRoute.routeKey)
    }

    private class FakeSavedTransitPairDao : SavedTransitPairDao {
        private val rows = MutableStateFlow<List<SavedTransitPairEntity>>(emptyList())
        private var nextId = 1L

        override fun observePairs(): Flow<List<SavedTransitPairEntity>> =
            rows

        override suspend fun maxSortOrder(): Int? =
            rows.value.maxOfOrNull { it.sortOrder }

        override suspend fun insertIgnoring(entity: SavedTransitPairEntity): Long {
            if (rows.value.any { it.stopKey == entity.stopKey && it.routeKey == entity.routeKey }) {
                return -1L
            }

            val id = nextId++
            rows.value = (rows.value + entity.copy(id = id))
                .sortedWith(compareBy<SavedTransitPairEntity> { it.sortOrder }.thenBy { it.id })
            return id
        }

        override suspend fun findIdByStopAliases(
            stopKeys: List<String>,
            routeKey: String,
            seoulArsId: String?,
            seoulStationId: String?,
        ): Long? =
            rows.value.firstOrNull { row ->
                row.routeKey == routeKey &&
                    row.matchesStopAliases(stopKeys, seoulArsId, seoulStationId)
            }?.id

        override suspend fun touchByStopAliases(
            stopKeys: List<String>,
            routeKey: String,
            seoulArsId: String?,
            seoulStationId: String?,
            updatedAtMillis: Long,
        ) {
            rows.value = rows.value.map { row ->
                if (
                    row.routeKey == routeKey &&
                    row.matchesStopAliases(stopKeys, seoulArsId, seoulStationId)
                ) {
                    row.copy(updatedAtMillis = updatedAtMillis)
                } else {
                    row
                }
            }
        }

        override suspend fun updateStopLocationByStopAliases(
            stopKeys: List<String>,
            seoulArsId: String?,
            seoulStationId: String?,
            stopLatitude: Double,
            stopLongitude: Double,
            updatedAtMillis: Long,
        ) {
            rows.value = rows.value.map { row ->
                if (row.matchesStopAliases(stopKeys, seoulArsId, seoulStationId)) {
                    row.copy(
                        stopLatitude = stopLatitude,
                        stopLongitude = stopLongitude,
                        updatedAtMillis = updatedAtMillis,
                    )
                } else {
                    row
                }
            }
        }

        private fun SavedTransitPairEntity.matchesStopAliases(
            stopKeys: List<String>,
            seoulArsId: String?,
            seoulStationId: String?,
        ): Boolean =
            stopKey in stopKeys ||
                (seoulArsId != null && stopSeoulArsId == seoulArsId) ||
                (seoulStationId != null && stopSeoulStationId == seoulStationId)

        override suspend fun deleteById(id: Long) {
            rows.value = rows.value.filterNot { it.id == id }
        }

        override suspend fun findSortOrdersByIds(ids: List<Long>): List<SavedTransitPairSortOrderUpdate> =
            rows.value
                .filter { it.id in ids }
                .map {
                    SavedTransitPairSortOrderUpdate(
                        id = it.id,
                        sortOrder = it.sortOrder,
                    )
                }

        override suspend fun updateSortOrder(
            id: Long,
            sortOrder: Int,
            updatedAtMillis: Long,
        ) {
            rows.value = rows.value.map { row ->
                if (row.id == id) {
                    row.copy(
                        sortOrder = sortOrder,
                        updatedAtMillis = updatedAtMillis,
                    )
                } else {
                    row
                }
            }.sortedWith(compareBy<SavedTransitPairEntity> { it.sortOrder }.thenBy { it.id })
        }
    }

    private val seoul = TransitCity(
        displayName = "Seoul",
        normalizedName = "seoul",
        providerIds = ProviderCityIds(isSeoul = true),
    )

    private val gyeonggi = TransitCity(
        displayName = "Gyeonggi",
        normalizedName = "gyeonggi",
        providerIds = ProviderCityIds(gbisAreaId = "200000000"),
    )

    private val seoulStop = TransitStopRef(
        displayId = "09168",
        displayName = "Samyang",
        providerIds = ProviderStopIds(
            seoulArsId = "09168",
            seoulStationId = "900000168",
        ),
    )

    private fun route(
        number: String,
        seoulBusRouteId: String? = null,
        gbisRouteId: String? = null,
        routeType: TransitRouteType? = null,
    ): TransitRouteRef =
        TransitRouteRef(
            routeNumber = RouteNumber(number),
            providerIds = ProviderRouteIds(
                seoulBusRouteId = seoulBusRouteId,
                gbisRouteId = gbisRouteId,
            ),
            routeType = routeType,
        )
}
