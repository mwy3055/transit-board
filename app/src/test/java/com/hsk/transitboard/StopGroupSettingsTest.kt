package com.hsk.transitboard

import com.hsk.transitboard.data.bus.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class StopGroupSettingsTest {
    private val city = TransitCity("서울", "seoul", ProviderCityIds(isSeoul = true))
    private fun pair(id: Long, stopId: String) = SavedTransitRouteStopPair(
        id, city, TransitStopRef(stopId, "정류장 $stopId", ProviderStopIds(seoulArsId = stopId)),
        city, TransitRouteRef(RouteNumber("$id"), ProviderRouteIds(seoulBusRouteId = "$id")),
        id.toInt(), 0, 0,
    )
    private val pairs = listOf(pair(1, "001"), pair(2, "001"), pair(3, "002"), pair(4, "003"))
    private fun key(pair: SavedTransitRouteStopPair) = savedStopIdentity(pair.stopCity, pair.stop).serialized

    @Test fun `all contains ungrouped stops and all routes`() {
        assertEquals(pairs, pairsForStopGroup(pairs, null))
        assertEquals(listOf("all"), StopGroupSettings().tabIds)
    }
    @Test fun `membership includes every route at the stop`() {
        val commute = StopGroup("commute", "출근", setOf(key(pairs[0])))
        assertEquals(listOf(1L, 2L), pairsForStopGroup(pairs, commute).map { it.id })
    }
    @Test fun `changing one membership leaves all and overlapping group intact`() {
        val commute = StopGroup("commute", "출근", setOf(key(pairs[0]), key(pairs[2])))
        val home = StopGroup("home", "퇴근", setOf(key(pairs[2])))
        val edited = commute.copy(stopKeys = commute.stopKeys - key(pairs[2]))
        assertEquals(listOf(1L, 2L), pairsForStopGroup(pairs, edited).map { it.id })
        assertEquals(listOf(3L), pairsForStopGroup(pairs, home).map { it.id })
        assertEquals(pairs, pairsForStopGroup(pairs, null))
    }
    @Test fun `empty and unavailable stop memberships do not hide all`() {
        val group = StopGroup("empty", "주말", setOf("no-longer-saved"))
        assertTrue(pairsForStopGroup(pairs, group).isEmpty())
        assertEquals(4, pairsForStopGroup(pairs, null).size)
    }
    @Test fun `default follows stable id through rename and falls back when missing`() {
        val group = StopGroup("id", "출근", emptySet())
        val settings = StopGroupSettings(listOf(group), "id")
        assertEquals("id", settings.copy(groups = listOf(group.copy(name = "평일"))).effectiveDefaultTabId)
        assertEquals("all", settings.copy(defaultTabId = "missing").effectiveDefaultTabId)
    }
    @Test fun `settings survive serialization with overlapping stops and non ASCII names`() {
        val settings = StopGroupSettings(listOf(
            StopGroup("a", "출근", setOf(key(pairs[0]), key(pairs[2]))),
            StopGroup("b", "퇴근 🚌", setOf(key(pairs[2]))),
        ), "b")
        assertEquals(settings, StopGroupSettingsCodec.decode(StopGroupSettingsCodec.encode(settings)))
    }
    @Test fun `corrupt or unsupported data is rejected instead of silently resetting`() {
        assertThrows(Exception::class.java) { StopGroupSettingsCodec.decode("broken-json") }
        assertThrows(IllegalArgumentException::class.java) {
            StopGroupSettingsCodec.decode("{\"version\":2}")
        }
        assertThrows(IllegalArgumentException::class.java) {
            StopGroupSettingsCodec.encode(StopGroupSettings(listOf(StopGroup("all", "내 그룹", emptySet()))))
        }
    }
    @Test fun `names reject whitespace reserved duplicate and oversized names`() {
        val groups = listOf(StopGroup("a", "출근", emptySet()))
        for (name in listOf(" ", "전체", " 출근 ", "가".repeat(21))) {
            assertNotNull(stopGroupNameError(name, groups, null), name)
        }
        assertNull(stopGroupNameError("출근", groups, "a"))
        assertNull(stopGroupNameError("가".repeat(20), groups, null))
    }
    @Test fun `duplicate group ids are rejected before saving`() {
        assertThrows(IllegalArgumentException::class.java) {
            StopGroupSettings(listOf(StopGroup("a", "출근", emptySet()), StopGroup("a", "퇴근", emptySet()))).validate()
        }
    }
}
