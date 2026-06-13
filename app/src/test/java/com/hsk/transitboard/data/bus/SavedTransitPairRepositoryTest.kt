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

        val firstId = repository.upsertPair(pair)
        time = 2000L
        val secondId = repository.upsertPair(pair)

        val saved = repository.observePairs().first()

        assertEquals(firstId, secondId)
        assertEquals(1, saved.size)
        assertEquals(0, saved.single().sortOrder)
        assertEquals(1000L, saved.single().createdAtMillis)
        assertEquals(2000L, saved.single().updatedAtMillis)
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

        override suspend fun findIdByKeys(
            stopKey: String,
            routeKey: String,
        ): Long? =
            rows.value.firstOrNull { it.stopKey == stopKey && it.routeKey == routeKey }?.id

        override suspend fun touchByKeys(
            stopKey: String,
            routeKey: String,
            updatedAtMillis: Long,
        ) {
            rows.value = rows.value.map { row ->
                if (row.stopKey == stopKey && row.routeKey == routeKey) {
                    row.copy(updatedAtMillis = updatedAtMillis)
                } else {
                    row
                }
            }
        }

        override suspend fun deleteById(id: Long) {
            rows.value = rows.value.filterNot { it.id == id }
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
