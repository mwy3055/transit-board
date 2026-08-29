package com.hsk.transitboard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ArrivalAutoRefreshTest {
    @Test
    fun `automatic refresh interval is fifteen seconds`() {
        assertEquals(15_000L, ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS)
        assertEquals(
            15,
            arrivalRefreshCountdownUiState(
                remainingMillis = ARRIVAL_AUTO_REFRESH_INTERVAL_MILLIS,
            ).secondsRemaining,
        )
    }

    @Test
    fun `countdown seconds round up until the interval expires`() {
        assertEquals(15, arrivalRefreshCountdownUiState(14_999L).secondsRemaining)
        assertEquals(14, arrivalRefreshCountdownUiState(14_000L).secondsRemaining)
        assertEquals(1, arrivalRefreshCountdownUiState(1L).secondsRemaining)
        assertEquals(0, arrivalRefreshCountdownUiState(0L).secondsRemaining)
    }

    @Test
    fun `circular progress decreases and clamps to the timer range`() {
        assertEquals(1.0f, arrivalRefreshCountdownUiState(20_000L).progress, 1e-6f)
        assertEquals(0.5f, arrivalRefreshCountdownUiState(7_500L).progress, 1e-6f)
        assertEquals(0.0f, arrivalRefreshCountdownUiState(-1L).progress, 1e-6f)
    }

    @Test
    fun `countdown keeps the remaining clockwise path after elapsed progress`() {
        val full = arrivalRefreshCountdownPathRange(progress = 1.0f)
        val threeQuarters = arrivalRefreshCountdownPathRange(progress = 0.75f)
        val half = arrivalRefreshCountdownPathRange(progress = 0.5f)

        assertEquals(0.0f, full.startFraction, 1e-6f)
        assertEquals(1.0f, full.endFraction, 1e-6f)
        assertEquals(0.25f, threeQuarters.startFraction, 1e-6f)
        assertEquals(1.0f, threeQuarters.endFraction, 1e-6f)
        assertEquals(0.5f, half.startFraction, 1e-6f)
        assertEquals(1.0f, half.endFraction, 1e-6f)
    }

    @Test
    fun `automatic refresh waits for saved pairs loading completion and timer expiry`() {
        assertFalse(
            shouldRequestArrivalAutoRefresh(
                hasSavedPairs = false,
                isRefreshing = false,
                remainingMillis = 0L,
            ),
        )
        assertFalse(
            shouldRequestArrivalAutoRefresh(
                hasSavedPairs = true,
                isRefreshing = true,
                remainingMillis = 0L,
            ),
        )
        assertFalse(
            shouldRequestArrivalAutoRefresh(
                hasSavedPairs = true,
                isRefreshing = false,
                remainingMillis = 1L,
            ),
        )
        assertTrue(
            shouldRequestArrivalAutoRefresh(
                hasSavedPairs = true,
                isRefreshing = false,
                remainingMillis = 0L,
            ),
        )
    }
}
