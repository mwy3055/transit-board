package com.hsk.transitboard

import androidx.compose.ui.text.font.FontWeight
import com.hsk.transitboard.data.bus.TransitStopRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RouteStopLabelTest {
    @Test
    fun `recognizes pass through labels in stop names across providers`() {
        listOf(
            "사천교(경유)", "하늘IC경유", "솔빛터널 [무정차]", "강변교차로（미정차）",
            "해솔역( 미 정 차 ) 시청방면", "중앙로 무정차통과", "동문고가(통과)",
            "터널입구(가상)", "가상정류장", "북문(승하차 불가)", "남문(정차 안함)",
        ).forEach { name ->
            assertTrue(TransitStopRef("09100", name).isPassThrough(), name)
        }
    }

    @Test
    fun `the displayed stop number can carry the only pass through label`() {
        assertTrue(TransitStopRef("미정차", "동문고가").isPassThrough())
        assertTrue(TransitStopRef("무정차").isPassThrough())
    }

    @Test
    fun `keeps ordinary names and stops with only a numeric ID`() {
        listOf("경유주유소", "시청교통과", "가상리", "종합운동장(중)", "시청역", "", null).forEach { name ->
            assertFalse(TransitStopRef("09100", name).isPassThrough(), name)
        }
        assertFalse(TransitStopRef("0").isPassThrough())
    }

    @Test
    fun `find keeps gray matches bold and uses blue by default`() {
        val match = highlight("하늘IC(경유)", "하늘", SearchMuted).spanStyles.single()
        assertEquals(SearchMuted, match.item.color)
        assertEquals(FontWeight.Bold, match.item.fontWeight)
        assertEquals(SearchBlue, highlight("하늘공원", "하늘").spanStyles.single().item.color)
    }
}
