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
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class StopOrderSettingsTest {
    private val seoul = TransitCity("서울", "seoul", ProviderCityIds(isSeoul = true))

    @Test
    fun `previous settings JSON keeps groups and default with no explicit stop order`() {
        val previous = """{"groups":[{"id":"commute","name":"출근","stopKeys":["seoul-ars:001"]}],"defaultTabId":"commute","version":1}"""

        assertEquals(
            StopGroupSettings(
                groups = listOf(StopGroup("commute", "출근", setOf("seoul-ars:001"))),
                defaultTabId = "commute",
            ),
            StopGroupSettingsCodec.decode(previous),
        )
        assertEquals(StopGroupSettings(), StopGroupSettingsCodec.decode("{}"))
    }

    @Test
    fun `stop order round trip retains overlapping groups default and absent stop metadata`() {
        val settings = StopGroupSettings(
            groups = listOf(
                StopGroup("commute", "출근", setOf("seoul-ars:001", "seoul-ars:002")),
                StopGroup("home", "퇴근", setOf("seoul-ars:002")),
            ),
            defaultTabId = "home",
            stopOrder = listOf("seoul-ars:002", "seoul-ars:001", "previously-saved-stop"),
        )

        assertEquals(settings, StopGroupSettingsCodec.decode(StopGroupSettingsCodec.encode(settings)))
        assertEquals(1, settings.version)
    }

    @Test
    fun `whole stop reorder preserves route sequence all pair fields and exact instances`() {
        val aSecondRoute = pair(1, "001", sortOrder = 9)
        val bRoute = pair(2, "002", sortOrder = 2)
        val aFirstRoute = pair(3, "001", sortOrder = 1)
        val cRoute = pair(4, "003", sortOrder = 7)
        val pairs = listOf(aSecondRoute, bRoute, aFirstRoute, cRoute)

        val result = pairsInStopOrder(pairs, listOf(key(bRoute), key(aSecondRoute)))

        val expected = listOf(bRoute, aSecondRoute, aFirstRoute, cRoute)
        assertEquals(expected, result)
        expected.zip(result).forEach { (before, after) -> assertSame(before, after) }
        assertEquals(listOf(2, 9, 1, 7), result.map { it.sortOrder })
    }

    @Test
    fun `empty saved order preserves existing pairs exactly`() {
        val pairs = listOf(pair(1, "001"), pair(2, "002"), pair(3, "001"))

        assertSame(pairs, pairsInStopOrder(pairs, emptyList()))
    }

    @Test
    fun `missing order keys are ignored and new stops append in first seen order`() {
        val a = pair(1, "001")
        val b = pair(2, "002")
        val c = pair(3, "003")
        val bAnother = pair(4, "002")

        assertEquals(
            listOf(c, a, b, bAnother),
            pairsInStopOrder(listOf(a, b, c, bAnother), listOf("absent-key", key(c))),
        )
        assertEquals(emptyList<SavedTransitRouteStopPair>(), pairsInStopOrder(emptyList(), listOf("absent-key")))
    }

    @Test
    fun `identical display stop IDs in multiple cities and providers remain distinct`() {
        val seoulPair = pair(1, "001")
        val gbisPair = pair(
            2, "001", city = TransitCity("수원", "suwon", ProviderCityIds(gbisAreaId = "1")),
            providerIds = ProviderStopIds(gbisStationId = "001"),
        )
        val tagoPair = pair(
            3, "001", city = TransitCity("대전", "daejeon", ProviderCityIds(tagoCityCode = "25")),
            providerIds = ProviderStopIds(tagoNodeId = "001"),
        )
        val displayPair = pair(4, "001", city = TransitCity("도시 A"), providerIds = ProviderStopIds())
        val otherDisplayPair = pair(5, "001", city = TransitCity("도시 B"), providerIds = ProviderStopIds())
        val pairs = listOf(seoulPair, gbisPair, tagoPair, displayPair, otherDisplayPair)

        assertEquals(5, pairs.map(::key).distinct().size)
        assertEquals(
            listOf(otherDisplayPair, tagoPair, gbisPair, seoulPair, displayPair),
            pairsInStopOrder(pairs, listOf(key(otherDisplayPair), key(tagoPair), key(gbisPair))),
        )
    }

    @Test
    fun `arrival groups apply manual order while retaining existing route ordering`() {
        val aSecond = pair(1, "001", sortOrder = 5)
        val b = pair(2, "002", sortOrder = 2)
        val aFirst = pair(3, "001", sortOrder = 0)
        val c = pair(4, "003", sortOrder = 7)

        val result = buildLocationAwareStopGroups(
            pairs = listOf(aSecond, b, aFirst, c),
            currentLocation = null,
            stopOrder = listOf(key(c), key(b), key(aFirst)),
        )

        assertEquals(listOf("003", "002", "001"), result.groups.map { it.stop.displayId })
        assertEquals(listOf(aFirst, aSecond), result.groups.last().pairs)
        assertEquals(emptyList<NearbySavedStop>(), result.nearbyStops)
    }

    @Test
    fun `nearby promotion follows two nearest then retains manual order of remaining stops`() {
        val a = pair(1, "001").copy(stopLocation = coordinateMetersEastOfOrigin(400.0))
        val b = pair(2, "002").copy(stopLocation = coordinateMetersEastOfOrigin(200.0))
        val c = pair(3, "003").copy(stopLocation = coordinateMetersEastOfOrigin(1_500.0))
        val d = pair(4, "004").copy(stopLocation = coordinateMetersEastOfOrigin(3_000.0))

        val result = buildLocationAwareStopGroups(
            pairs = listOf(a, b, c, d),
            currentLocation = GeoCoordinate(0.0, 0.0),
            stopOrder = listOf(key(d), key(c), key(a), key(b)),
        )

        assertEquals(listOf("002", "001", "004", "003"), result.groups.map { it.stop.displayId })
        assertEquals(listOf(key(b), key(a)), result.nearbyStops.map { it.identity.serialized })
    }

    @Test
    fun `unknown manual keys append new arrival groups stably`() {
        val a = pair(1, "001")
        val b = pair(2, "002")
        val c = pair(3, "003")
        val groups = listOf(a, b, c).toSavedStopGroups()

        val result = stopGroupsInOrder(groups, listOf("absent", key(c)))

        assertEquals(listOf(groups[2], groups[0], groups[1]), result)
        result.forEach { group -> assertSame(groups.first { it.identity == group.identity }, group) }
    }

    @Test
    fun `save reconciliation retains draft order adds concurrent stops and keeps absent metadata`() {
        assertEquals(
            listOf("C", "A", "B", "new", "absent"),
            reconcileStopOrder(
                draftOrder = listOf("C", "A", "B"),
                currentStopKeys = listOf("A", "B", "C", "new"),
                previousOrder = listOf("A", "absent", "B", "C"),
            ),
        )
    }

    @Test
    fun `stops removed during editing and previous keys survive reconciliation`() {
        assertEquals(
            listOf("removed-during-edit", "A", "absent"),
            reconcileStopOrder(
                draftOrder = listOf("removed-during-edit", "A"),
                currentStopKeys = listOf("A"),
                previousOrder = listOf("absent", "A"),
            ),
        )
        assertEquals(listOf("absent"), reconcileStopOrder(emptyList(), emptyList(), listOf("absent")))
    }

    @Test
    fun `duplicate or blank saved keys are rejected instead of losing metadata`() {
        for (keys in listOf(listOf("A", "A"), listOf("A", ""), listOf(" "))) {
            assertThrows(IllegalArgumentException::class.java) {
                StopGroupSettingsCodec.encode(StopGroupSettings(stopOrder = keys))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            StopGroupSettingsCodec.decode("""{"stopOrder":["A","A"]}""")
        }
    }

    @Test
    fun `editing all freezes the legacy fallback for unedited groups`() {
        val legacy = listOf("B", "A", "C", "absent")
        val settings = StopGroupSettings(
            groups = listOf(
                StopGroup("commute", "출근", setOf("A", "B")),
                StopGroup("home", "퇴근", setOf("B", "C")),
            ),
            defaultTabId = "commute",
            stopOrder = legacy,
        )

        val result = settings.withStopOrderForTab("all", listOf("C", "A", "B"), listOf("A", "B", "C"))

        assertEquals(listOf("C", "A", "B", "absent"), result.stopOrderForTab("all"))
        assertEquals(legacy, result.stopOrderForTab("commute"))
        assertEquals(legacy, result.stopOrderForTab("home"))
        assertSame(settings.stopOrder, result.stopOrder)
        assertEquals(settings.groups, result.groups)
        assertEquals(settings.defaultTabId, result.defaultTabId)
        assertEquals(setOf("all"), result.stopOrdersByTabId.keys)
    }

    @Test
    fun `overlapping stops reorder independently in selected lists`() {
        val a = pair(1, "001")
        val b = pair(2, "002")
        val c = pair(3, "003")
        val commute = StopGroup("commute", "출근", setOf(key(a), key(b)))
        val home = StopGroup("home", "퇴근", setOf(key(a), key(b), key(c)))
        val settings = StopGroupSettings(
            groups = listOf(commute, home),
            stopOrdersByTabId = mapOf("all" to listOf(key(c), key(b), key(a))),
        )

        val result = settings
            .withStopOrderForTab("commute", listOf(key(b), key(a)), listOf(key(a), key(b)))
            .withStopOrderForTab("home", listOf(key(a), key(b), key(c)), listOf(key(a), key(b), key(c)))

        val pairs = listOf(a, b, c)
        assertEquals(
            listOf(b, a),
            pairsInStopOrder(pairsForStopGroup(pairs, commute), result.stopOrderForTab(commute.id)),
        )
        assertEquals(
            listOf(a, b, c),
            pairsInStopOrder(pairsForStopGroup(pairs, home), result.stopOrderForTab(home.id)),
        )
        assertEquals(listOf(c, b, a), pairsInStopOrder(pairs, result.stopOrderForTab("all")))
        assertEquals(emptyList<String>(), result.stopOrder)
    }

    @Test
    fun `editing one group changes only its map entry and preserves orphan metadata`() {
        val settings = StopGroupSettings(
            groups = listOf(StopGroup("commute", "출근", setOf("A", "B")), StopGroup("home", "퇴근", setOf("B"))),
            defaultTabId = "home",
            stopOrder = listOf("legacy"),
            stopOrdersByTabId = mapOf(
                "all" to listOf("A", "B"),
                "commute" to listOf("A", "B"),
                "home" to listOf("B", "unavailable-home-stop"),
                "removed-group" to listOf("historical-stop"),
            ),
        )

        val result = settings.withStopOrderForTab("commute", listOf("B", "A"), listOf("A", "B"))

        assertEquals(listOf("B", "A"), result.stopOrderForTab("commute"))
        assertEquals(
            settings.stopOrdersByTabId - "commute",
            result.stopOrdersByTabId - "commute",
        )
        assertSame(settings.stopOrdersByTabId.getValue("all"), result.stopOrdersByTabId.getValue("all"))
        assertEquals(settings.copy(stopOrdersByTabId = result.stopOrdersByTabId), result)
    }

    @Test
    fun `legacy JSON applies fallback to each list and new JSON retains independent orders`() {
        val previous = """{"groups":[{"id":"commute","name":"출근","stopKeys":["A","B"]}],"defaultTabId":"commute","version":1,"stopOrder":["B","A","absent"]}"""
        val settings = StopGroupSettingsCodec.decode(previous)

        assertEquals(emptyMap<String, List<String>>(), settings.stopOrdersByTabId)
        assertEquals(listOf("B", "A", "absent"), settings.stopOrderForTab("all"))
        assertEquals(settings.stopOrder, settings.stopOrderForTab("commute"))

        val updated = settings.withStopOrderForTab("commute", listOf("A", "B"), listOf("A", "B"))
            .copy(stopOrdersByTabId = mapOf(
                "commute" to listOf("A", "B", "absent"),
                "all" to emptyList(),
                "removed-group" to listOf("old-stop"),
            ))

        assertEquals(updated, StopGroupSettingsCodec.decode(StopGroupSettingsCodec.encode(updated)))
        assertEquals(emptyList<String>(), updated.stopOrderForTab("all"))
        assertEquals(listOf("B", "A", "absent"), updated.stopOrderForTab("unedited-list"))
        assertEquals(1, updated.version)
    }

    @Test
    fun `membership changes append new members and retain absent selected-list keys`() {
        val settings = StopGroupSettings(
            stopOrder = listOf("global"),
            stopOrdersByTabId = mapOf(
                "commute" to listOf("A", "removed-member", "B"),
                "home" to listOf("B", "A"),
            ),
        )

        val result = settings.withStopOrderForTab(
            tabId = "commute",
            draftOrder = listOf("B", "A", "removed-during-edit"),
            currentStopKeys = listOf("A", "B", "new-member"),
        )

        assertEquals(
            listOf("B", "A", "removed-during-edit", "new-member", "removed-member"),
            result.stopOrderForTab("commute"),
        )
        assertEquals(settings.stopOrderForTab("home"), result.stopOrderForTab("home"))
        assertEquals(settings.stopOrderForTab("all"), result.stopOrderForTab("all"))
    }

    @Test
    fun `blank map tab IDs and invalid per-list keys are rejected but orphan IDs are retained`() {
        val invalidMaps = listOf(
            mapOf("" to listOf("A")),
            mapOf(" " to emptyList()),
            mapOf("all" to listOf("A", "A")),
            mapOf("commute" to listOf("A", "")),
            mapOf("commute" to listOf(" ")),
        )
        invalidMaps.forEach { orders ->
            assertThrows(IllegalArgumentException::class.java) {
                StopGroupSettingsCodec.encode(StopGroupSettings(stopOrdersByTabId = orders))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            StopGroupSettingsCodec.decode("""{"stopOrdersByTabId":{"all":["A","A"]}}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            StopGroupSettings().withStopOrderForTab(" ", emptyList(), emptyList())
        }
        val orphan = StopGroupSettings(stopOrdersByTabId = mapOf("removed-group" to listOf("old-stop")))
        assertEquals(orphan, StopGroupSettingsCodec.decode(StopGroupSettingsCodec.encode(orphan)))
    }

    private fun key(pair: SavedTransitRouteStopPair): String = savedStopIdentity(pair.stopCity, pair.stop).serialized

    private fun coordinateMetersEastOfOrigin(distanceMeters: Double): GeoCoordinate = GeoCoordinate(
        latitude = 0.0,
        longitude = Math.toDegrees(distanceMeters / 6_371_000.0),
    )

    private fun pair(
        id: Long,
        stopId: String,
        sortOrder: Int = id.toInt(),
        city: TransitCity = seoul,
        providerIds: ProviderStopIds = ProviderStopIds(seoulArsId = stopId),
    ): SavedTransitRouteStopPair = SavedTransitRouteStopPair(
        id = id,
        stopCity = city,
        stop = TransitStopRef(stopId, "정류장 $stopId", providerIds),
        routeCity = city,
        route = TransitRouteRef(RouteNumber("route-$id"), ProviderRouteIds(tagoRouteId = "route-$id")),
        sortOrder = sortOrder,
        createdAtMillis = 10_000L + id,
        updatedAtMillis = 20_000L + id,
        stopLocation = GeoCoordinate(37.0 + id / 1_000.0, 127.0),
    )
}
