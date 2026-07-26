package com.hsk.transitboard.location

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LocationPermissionStateTest {
    @Test
    fun `first launch has not requested permission`() {
        assertEquals(
            LocationPermissionState.NotRequested,
            state(requestCount = 0),
        )
    }

    @Test
    fun `one denial can be requested once more`() {
        assertEquals(
            LocationPermissionState.Denied,
            state(requestCount = 1),
        )
    }

    @Test
    fun `two denials without rationale require app settings`() {
        assertEquals(
            LocationPermissionState.Blocked,
            state(requestCount = 2),
        )
    }

    @Test
    fun `approximate grant can request one precise upgrade`() {
        assertEquals(
            LocationPermissionState.Approximate,
            state(coarseGranted = true, requestCount = 1),
        )
    }

    @Test
    fun `repeated approximate grant uses app settings for precise upgrade`() {
        assertEquals(
            LocationPermissionState.ApproximateBlocked,
            state(coarseGranted = true, requestCount = 2),
        )
    }

    @Test
    fun `precise upgrade is attempted only once even when rationale remains available`() {
        assertEquals(
            LocationPermissionState.ApproximateBlocked,
            state(
                coarseGranted = true,
                requestCount = 2,
                shouldShowFineRationale = true,
            ),
        )
    }

    private fun state(
        fineGranted: Boolean = false,
        coarseGranted: Boolean = false,
        requestCount: Int,
        shouldShowFineRationale: Boolean = false,
        shouldShowCoarseRationale: Boolean = false,
    ): LocationPermissionState = determineLocationPermissionState(
        fineGranted = fineGranted,
        coarseGranted = coarseGranted,
        permissionRequestCount = requestCount,
        shouldShowFineRationale = shouldShowFineRationale,
        shouldShowCoarseRationale = shouldShowCoarseRationale,
    )
}
