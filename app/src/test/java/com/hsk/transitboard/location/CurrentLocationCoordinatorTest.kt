package com.hsk.transitboard.location

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CurrentLocationCoordinatorTest {
    @Test
    fun `recent accurate cache is provisional immediately and fresh fix becomes final`() = runTest {
        val cached = fix(
            provider = "fused",
            accuracyMeters = 50f,
            elapsedRealtimeNanos = 5_000_000_000L,
        )
        val fresh = fix(
            provider = "network",
            latitude = 37.1,
            accuracyMeters = 20f,
            elapsedRealtimeNanos = 10_000_000_000L,
        )
        val provisional = mutableListOf<LocationFix>()

        val result = collectCurrentLocation(
            providers = listOf("network"),
            cachedFixes = listOf(cached),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = {
                delay(200L)
                LocationProviderOutcome.Fix(fresh)
            },
            onProvisionalLocation = {
                assertEquals(0L, currentTime)
                provisional += it
            },
        )

        assertEquals(listOf(cached), provisional)
        assertEquals(LocationProviderOutcome.Fix(fresh), result)
        assertEquals(200L, currentTime)
    }

    @Test
    fun `cached provisional becomes final after refinement when providers stay silent`() = runTest {
        val cached = fix(provider = "fused", accuracyMeters = 40f)
        var requestCancelled = false

        val result = collectCurrentLocation(
            providers = listOf("gps"),
            cachedFixes = listOf(cached),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = {
                try {
                    awaitCancellation()
                } finally {
                    requestCancelled = true
                }
            },
            onProvisionalLocation = {},
        )

        assertEquals(LocationProviderOutcome.Fix(cached), result)
        assertEquals(750L, currentTime)
        assertTrue(requestCancelled)
    }

    @Test
    fun `first valid fix is provisional without waiting for silent gps`() = runTest {
        val network = fix(provider = "network", accuracyMeters = 80f)
        val provisionalTimes = mutableListOf<Long>()
        val gpsCancelled = CompletableDeferred<Unit>()

        val result = collectCurrentLocation(
            providers = listOf("network", "gps"),
            cachedFixes = emptyList(),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = { provider ->
                if (provider == "network") {
                    delay(100L)
                    LocationProviderOutcome.Fix(network)
                } else {
                    try {
                        awaitCancellation()
                    } finally {
                        gpsCancelled.complete(Unit)
                    }
                }
            },
            onProvisionalLocation = { provisionalTimes += currentTime },
        )

        assertEquals(listOf(100L), provisionalTimes)
        assertEquals(LocationProviderOutcome.Fix(network), result)
        assertEquals(850L, currentTime)
        assertTrue(gpsCancelled.isCompleted)
    }

    @Test
    fun `more accurate fix inside refinement window becomes final`() = runTest {
        val network = fix(provider = "network", accuracyMeters = 90f)
        val gps = fix(
            provider = "gps",
            latitude = 37.2,
            accuracyMeters = 8f,
            elapsedRealtimeNanos = 2L,
        )
        val provisional = mutableListOf<LocationFix>()

        val result = collectCurrentLocation(
            providers = listOf("network", "gps"),
            cachedFixes = emptyList(),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = { provider ->
                if (provider == "network") {
                    delay(100L)
                    LocationProviderOutcome.Fix(network)
                } else {
                    delay(500L)
                    LocationProviderOutcome.Fix(gps)
                }
            },
            onProvisionalLocation = { provisional += it },
        )

        assertEquals(listOf(network), provisional)
        assertEquals(LocationProviderOutcome.Fix(gps), result)
        assertEquals(500L, currentTime)
    }

    @Test
    fun `better fix after refinement window is cancelled and ignored`() = runTest {
        val network = fix(provider = "network", accuracyMeters = 90f)
        val lateGps = fix(provider = "gps", accuracyMeters = 5f)
        var lateGpsCancelled = false

        val result = collectCurrentLocation(
            providers = listOf("network", "gps"),
            cachedFixes = emptyList(),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = { provider ->
                if (provider == "network") {
                    delay(100L)
                    LocationProviderOutcome.Fix(network)
                } else {
                    try {
                        delay(1_000L)
                        LocationProviderOutcome.Fix(lateGps)
                    } finally {
                        lateGpsCancelled = true
                    }
                }
            },
            onProvisionalLocation = {},
        )

        assertEquals(LocationProviderOutcome.Fix(network), result)
        assertEquals(850L, currentTime)
        assertTrue(lateGpsCancelled)
    }

    @Test
    fun `invalid first coordinate is skipped before provisional callback`() = runTest {
        val invalid = fix(provider = "network", latitude = 91.0)
        val valid = fix(provider = "gps", latitude = 37.0, accuracyMeters = 10f)
        val provisional = mutableListOf<LocationFix>()

        val result = collectCurrentLocation(
            providers = listOf("network", "gps"),
            cachedFixes = emptyList(),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = { provider ->
                if (provider == "network") {
                    delay(100L)
                    LocationProviderOutcome.Fix(invalid)
                } else {
                    delay(200L)
                    LocationProviderOutcome.Fix(valid)
                }
            },
            onProvisionalLocation = { provisional += it },
        )

        assertEquals(listOf(valid), provisional)
        assertEquals(LocationProviderOutcome.Fix(valid), result)
        assertEquals(200L, currentTime)
    }

    @Test
    fun `silent providers time out at five seconds and are cancelled`() = runTest {
        val cancelledProviders = mutableSetOf<String>()

        val result = collectCurrentLocation(
            providers = listOf("fused", "gps", "network"),
            cachedFixes = emptyList(),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = { provider ->
                try {
                    awaitCancellation()
                } finally {
                    cancelledProviders += provider
                }
            },
            onProvisionalLocation = {},
        )

        assertEquals(LocationProviderOutcome.Unavailable, result)
        assertEquals(5_000L, currentTime)
        assertEquals(setOf("fused", "gps", "network"), cancelledProviders)
    }

    @Test
    fun `refinement window is clipped by the five second hard deadline`() = runTest {
        val lateNetwork = fix(provider = "network", accuracyMeters = 80f)
        var gpsCancelled = false

        val result = collectCurrentLocation(
            providers = listOf("network", "gps"),
            cachedFixes = emptyList(),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = { provider ->
                if (provider == "network") {
                    delay(4_800L)
                    LocationProviderOutcome.Fix(lateNetwork)
                } else {
                    try {
                        awaitCancellation()
                    } finally {
                        gpsCancelled = true
                    }
                }
            },
            onProvisionalLocation = {},
        )

        assertEquals(LocationProviderOutcome.Fix(lateNetwork), result)
        assertEquals(5_000L, currentTime)
        assertTrue(gpsCancelled)
    }

    @Test
    fun `permission denial is returned only when there is no valid fix`() = runTest {
        val result = collectCurrentLocation(
            providers = listOf("network", "gps"),
            cachedFixes = emptyList(),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = { provider ->
                delay(if (provider == "network") 100L else 200L)
                if (provider == "network") {
                    LocationProviderOutcome.PermissionDenied
                } else {
                    LocationProviderOutcome.Unavailable
                }
            },
            onProvisionalLocation = {},
        )

        assertEquals(LocationProviderOutcome.PermissionDenied, result)
        assertEquals(200L, currentTime)
    }

    @Test
    fun `unexpected provider failure is isolated as unavailable`() = runTest {
        val result = collectCurrentLocation(
            providers = listOf("network"),
            cachedFixes = emptyList(),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = { error("provider failed") },
            onProvisionalLocation = {},
        )

        assertEquals(LocationProviderOutcome.Unavailable, result)
        assertEquals(0L, currentTime)
    }

    @Test
    fun `valid fix wins over an observed permission denial`() = runTest {
        val valid = fix(provider = "gps", accuracyMeters = 15f)

        val result = collectCurrentLocation(
            providers = listOf("network", "gps"),
            cachedFixes = emptyList(),
            initialPermissionDenied = false,
            timeoutMillis = 5_000L,
            refinementWindowMillis = 750L,
            requestFix = { provider ->
                delay(if (provider == "network") 100L else 200L)
                if (provider == "network") {
                    LocationProviderOutcome.PermissionDenied
                } else {
                    LocationProviderOutcome.Fix(valid)
                }
            },
            onProvisionalLocation = {},
        )

        assertEquals(LocationProviderOutcome.Fix(valid), result)
    }

    @Test
    fun `caller cancellation cancels every pending provider without a callback`() = runTest {
        val started = mutableSetOf<String>()
        val cancelled = mutableSetOf<String>()
        val provisional = mutableListOf<LocationFix>()

        val job = launch {
            collectCurrentLocation(
                providers = listOf("fused", "gps", "network"),
                cachedFixes = emptyList(),
                initialPermissionDenied = false,
                timeoutMillis = 5_000L,
                refinementWindowMillis = 750L,
                requestFix = { provider ->
                    started += provider
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled += provider
                    }
                },
                onProvisionalLocation = { provisional += it },
            )
        }

        runCurrent()
        assertEquals(setOf("fused", "gps", "network"), started)
        job.cancelAndJoin()

        assertTrue(provisional.isEmpty())
        assertEquals(started, cancelled)
    }

    @Test
    fun `caller cancellation during refinement keeps one provisional and cancels peers`() = runTest {
        val network = fix(provider = "network", accuracyMeters = 80f)
        val provisional = mutableListOf<LocationFix>()
        var gpsCancelled = false

        val job = launch {
            collectCurrentLocation(
                providers = listOf("network", "gps"),
                cachedFixes = emptyList(),
                initialPermissionDenied = false,
                timeoutMillis = 5_000L,
                refinementWindowMillis = 750L,
                requestFix = { provider ->
                    if (provider == "network") {
                        delay(100L)
                        LocationProviderOutcome.Fix(network)
                    } else {
                        try {
                            awaitCancellation()
                        } finally {
                            gpsCancelled = true
                        }
                    }
                },
                onProvisionalLocation = { provisional += it },
            )
        }

        advanceTimeBy(100L)
        runCurrent()
        assertEquals(listOf(network), provisional)

        job.cancelAndJoin()
        assertEquals(listOf(network), provisional)
        assertTrue(gpsCancelled)
    }

    @Test
    fun `cache eligibility requires recent accurate non-future fix`() {
        val now = 20_000_000_000L

        assertTrue(
            fix(accuracyMeters = 100f, elapsedRealtimeNanos = now - 10_000_000_000L)
                .isEligibleCachedFix(now),
        )
        assertFalse(
            fix(accuracyMeters = 100.1f, elapsedRealtimeNanos = now - 1L)
                .isEligibleCachedFix(now),
        )
        assertFalse(
            fix(accuracyMeters = 50f, elapsedRealtimeNanos = now - 10_000_000_001L)
                .isEligibleCachedFix(now),
        )
        assertFalse(
            fix(accuracyMeters = 50f, elapsedRealtimeNanos = now + 1L)
                .isEligibleCachedFix(now),
        )
        assertFalse(
            fix(accuracyMeters = 50f, elapsedRealtimeNanos = 0L)
                .isEligibleCachedFix(now),
        )
        assertFalse(
            fix(latitude = Double.NaN, elapsedRealtimeNanos = now)
                .isEligibleCachedFix(now),
        )
    }

    @Test
    fun `ranking uses accuracy then recency then provider priority`() {
        val accurate = fix(provider = "network", accuracyMeters = 10f, elapsedRealtimeNanos = 1L)
        val recent = fix(provider = "network", accuracyMeters = 20f, elapsedRealtimeNanos = 3L)
        assertEquals(accurate, listOf(recent, accurate).minWith(locationFixComparator))

        val olderGps = fix(provider = "gps", accuracyMeters = 20f, elapsedRealtimeNanos = 2L)
        assertEquals(recent, listOf(olderGps, recent).minWith(locationFixComparator))

        val fused = fix(provider = "fused", accuracyMeters = 20f, elapsedRealtimeNanos = 2L)
        assertEquals(fused, listOf(olderGps, fused).minWith(locationFixComparator))
    }

    private fun fix(
        provider: String = "fused",
        latitude: Double = 37.0,
        longitude: Double = 127.0,
        accuracyMeters: Float? = 30f,
        capturedAtMillis: Long = 1_000L,
        elapsedRealtimeNanos: Long = 1L,
    ): LocationFix = LocationFix(
        provider = provider,
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = accuracyMeters,
        capturedAtMillis = capturedAtMillis,
        elapsedRealtimeNanos = elapsedRealtimeNanos,
    )
}
