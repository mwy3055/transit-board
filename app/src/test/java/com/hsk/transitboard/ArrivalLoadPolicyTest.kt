package com.hsk.transitboard

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ArrivalLoadPolicyTest {
    @Test
    fun `first non-empty selection reloads arrivals`() {
        assertTrue(
            shouldReloadArrivalsForSelectionChange(
                previousPairIds = emptySet(),
                currentPairIds = setOf(1L, 2L),
            ),
        )
    }

    @Test
    fun `added route reloads arrivals`() {
        assertTrue(
            shouldReloadArrivalsForSelectionChange(
                previousPairIds = setOf(1L, 2L),
                currentPairIds = setOf(1L, 2L, 3L),
            ),
        )
    }

    @Test
    fun `deleted route does not reload arrivals`() {
        assertFalse(
            shouldReloadArrivalsForSelectionChange(
                previousPairIds = setOf(1L, 2L, 3L),
                currentPairIds = setOf(1L, 3L),
            ),
        )
    }

    @Test
    fun `reordered routes do not reload arrivals`() {
        assertFalse(
            shouldReloadArrivalsForSelectionChange(
                previousPairIds = setOf(1L, 2L, 3L),
                currentPairIds = setOf(3L, 2L, 1L),
            ),
        )
    }

    @Test
    fun `empty selection does not request a reload`() {
        assertFalse(
            shouldReloadArrivalsForSelectionChange(
                previousPairIds = setOf(1L),
                currentPairIds = emptySet(),
            ),
        )
    }
}
