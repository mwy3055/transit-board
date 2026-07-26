package com.hsk.transitboard.data.bus

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedTransitPairDaoInstrumentedTest {
    private val database = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext,
        TransitBoardDatabase::class.java,
    ).build()
    private val repository = DefaultSavedTransitPairRepository(
        dao = database.savedTransitPairDao(),
        nowMillis = { 1_000L },
    )

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun stationAndArsAliasesReuseTheSameSavedPair() = runBlocking {
        val route = TransitRouteRef(
            routeNumber = RouteNumber("104"),
            providerIds = ProviderRouteIds(seoulBusRouteId = "route-104"),
        )
        val stationAndArsStop = TransitStopRef(
            displayId = "09168",
            displayName = "삼양동사거리",
            providerIds = ProviderStopIds(
                seoulArsId = "09168",
                seoulStationId = "station-09168",
            ),
        )
        val originalId = repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = stationAndArsStop,
                routeCity = seoul,
                route = route,
            ),
        )
        val location = GeoCoordinate(latitude = 37.6265, longitude = 127.0184)

        val arsOnlyId = repository.upsertPair(
            TransitRouteStopPair(
                stopCity = seoul,
                stop = stationAndArsStop.copy(
                    providerIds = ProviderStopIds(seoulArsId = "09168"),
                ),
                routeCity = seoul,
                route = route,
                stopLocation = location,
            ),
        )

        val saved = repository.observePairs().first()
        assertEquals(originalId, arsOnlyId)
        assertEquals(1, saved.size)
        assertEquals(location, saved.single().stopLocation)
    }

    private val seoul = TransitCity(
        displayName = "서울특별시",
        normalizedName = "서울특별시",
        providerIds = ProviderCityIds(isSeoul = true),
    )
}
