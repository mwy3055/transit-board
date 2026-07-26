package com.hsk.transitboard.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.SystemClock
import androidx.annotation.RequiresPermission
import androidx.core.location.LocationManagerCompat
import com.hsk.transitboard.data.bus.GeoCoordinate
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Supplies a foreground location without retaining it beyond the caller's session. */
fun interface CurrentLocationProvider {
    @RequiresPermission(
        anyOf = [
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ],
    )
    /**
     * Calls [onProvisionalLocation] at most once before returning the refined result. If a
     * provisional location is reported, the terminal result is [CurrentLocationResult.Success]
     * unless the caller cancels the coroutine.
     */
    suspend fun currentLocation(
        onProvisionalLocation: (CurrentLocationResult.Success) -> Unit,
    ): CurrentLocationResult
}

sealed interface CurrentLocationResult {
    data class Success(
        val coordinate: GeoCoordinate,
        val accuracyMeters: Float?,
        val capturedAtMillis: Long,
    ) : CurrentLocationResult

    data object LocationDisabled : CurrentLocationResult

    data object PermissionDenied : CurrentLocationResult

    data object Unavailable : CurrentLocationResult
}

/** A framework-free fix so provider racing can be covered by local coroutine tests. */
internal data class LocationFix(
    val provider: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float?,
    val capturedAtMillis: Long,
    val elapsedRealtimeNanos: Long,
) {
    val hasValidCoordinate: Boolean
        get() = latitude.isFinite() &&
            latitude in -90.0..90.0 &&
            longitude.isFinite() &&
            longitude in -180.0..180.0

    val accuracyForRanking: Float
        get() = accuracyMeters
            ?.takeIf { it.isFinite() && it >= 0f }
            ?: Float.POSITIVE_INFINITY

    fun toSuccessResult(): CurrentLocationResult.Success =
        CurrentLocationResult.Success(
            coordinate = GeoCoordinate(latitude = latitude, longitude = longitude),
            accuracyMeters = accuracyMeters?.takeIf { it.isFinite() && it >= 0f },
            capturedAtMillis = capturedAtMillis,
        )
}

internal fun LocationFix.isEligibleCachedFix(
    nowElapsedRealtimeNanos: Long,
    maxAgeNanos: Long = MAX_CACHED_AGE_NANOS,
    maxAccuracyMeters: Float = MAX_CACHED_ACCURACY_METERS,
): Boolean {
    return hasValidCoordinate &&
        accuracyForRanking <= maxAccuracyMeters &&
        elapsedRealtimeNanos > 0L &&
        elapsedRealtimeNanos <= nowElapsedRealtimeNanos &&
        nowElapsedRealtimeNanos - elapsedRealtimeNanos <= maxAgeNanos
}

internal sealed interface LocationProviderOutcome {
    data class Fix(val location: LocationFix) : LocationProviderOutcome

    data object PermissionDenied : LocationProviderOutcome

    data object Unavailable : LocationProviderOutcome
}

internal val locationFixComparator: Comparator<LocationFix> =
    compareBy<LocationFix> { it.accuracyForRanking }
        .thenByDescending { it.elapsedRealtimeNanos }
        .thenBy { providerPriority(it.provider) }

/**
 * Races all enabled providers, publishes one provisional fix, then allows a short refinement
 * window before returning the best fix. The outer timeout is the hard budget for both phases.
 */
internal suspend fun collectCurrentLocation(
    providers: List<String>,
    cachedFixes: List<LocationFix>,
    initialPermissionDenied: Boolean,
    timeoutMillis: Long,
    refinementWindowMillis: Long,
    requestFix: suspend (String) -> LocationProviderOutcome,
    onProvisionalLocation: (LocationFix) -> Unit,
): LocationProviderOutcome = supervisorScope {
    require(timeoutMillis > 0) { "timeoutMillis must be positive" }
    require(refinementWindowMillis > 0) { "refinementWindowMillis must be positive" }

    val outcomes = Channel<LocationProviderOutcome>(capacity = providers.size.coerceAtLeast(1))
    val jobs = providers.map { provider ->
        launch {
            val outcome = try {
                requestFix(provider)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Throwable) {
                LocationProviderOutcome.Unavailable
            }
            outcomes.trySend(outcome)
        }
    }

    var completedProviderCount = 0
    var permissionDenied = initialPermissionDenied
    var bestFix = cachedFixes
        .asSequence()
        .filter { it.hasValidCoordinate }
        .minWithOrNull(locationFixComparator)

    fun record(outcome: LocationProviderOutcome) {
        when (outcome) {
            is LocationProviderOutcome.Fix -> {
                val candidate = outcome.location
                if (
                    candidate.hasValidCoordinate &&
                    (bestFix == null || locationFixComparator.compare(candidate, bestFix) < 0)
                ) {
                    bestFix = candidate
                }
            }

            LocationProviderOutcome.PermissionDenied -> permissionDenied = true
            LocationProviderOutcome.Unavailable -> Unit
        }
    }

    try {
        withTimeoutOrNull(timeoutMillis) {
            if (bestFix == null) {
                while (completedProviderCount < providers.size && bestFix == null) {
                    record(outcomes.receive())
                    completedProviderCount += 1
                }
            }

            bestFix?.let(onProvisionalLocation)

            if (bestFix != null && completedProviderCount < providers.size) {
                withTimeoutOrNull(refinementWindowMillis) {
                    while (completedProviderCount < providers.size) {
                        record(outcomes.receive())
                        completedProviderCount += 1
                    }
                }
            }
        }
    } finally {
        jobs.forEach { it.cancel() }
        outcomes.close()
    }

    bestFix?.let(LocationProviderOutcome::Fix)
        ?: if (permissionDenied) {
            LocationProviderOutcome.PermissionDenied
        } else {
            LocationProviderOutcome.Unavailable
        }
}

/**
 * Uses only the platform [LocationManager], avoiding a Google Play services dependency. A recent,
 * accurate platform cache can be shown immediately; all newly requested fixes share a five-second
 * hard deadline and a 750 ms refinement window.
 */
class LocationManagerCurrentLocationProvider(
    private val locationManager: LocationManager,
    private val callbackExecutor: Executor = DIRECT_EXECUTOR,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val refinementWindowMillis: Long = DEFAULT_REFINEMENT_WINDOW_MILLIS,
    private val elapsedRealtimeNanos: () -> Long = SystemClock::elapsedRealtimeNanos,
) : CurrentLocationProvider {

    constructor(
        context: Context,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    ) : this(
        locationManager = context.applicationContext.getSystemService(Context.LOCATION_SERVICE)
            as LocationManager,
        timeoutMillis = timeoutMillis,
    )

    init {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        require(refinementWindowMillis > 0) { "refinementWindowMillis must be positive" }
    }

    @SuppressLint("MissingPermission")
    @RequiresPermission(
        anyOf = [
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ],
    )
    override suspend fun currentLocation(
        onProvisionalLocation: (CurrentLocationResult.Success) -> Unit,
    ): CurrentLocationResult {
        val locationEnabled = try {
            LocationManagerCompat.isLocationEnabled(locationManager)
        } catch (_: SecurityException) {
            return CurrentLocationResult.PermissionDenied
        }
        if (!locationEnabled) return CurrentLocationResult.LocationDisabled

        val discovery = discoverEnabledProviders()
        if (discovery.providers.isEmpty()) {
            return if (discovery.permissionDenied) {
                CurrentLocationResult.PermissionDenied
            } else {
                CurrentLocationResult.Unavailable
            }
        }

        val cachedFixDiscovery = discoverEligibleCachedFixes(discovery.providers)
        return when (
            val outcome = collectCurrentLocation(
                providers = discovery.providers,
                cachedFixes = cachedFixDiscovery.fixes,
                initialPermissionDenied =
                    discovery.permissionDenied || cachedFixDiscovery.permissionDenied,
                timeoutMillis = timeoutMillis,
                refinementWindowMillis = refinementWindowMillis,
                requestFix = ::requestCurrentFix,
                onProvisionalLocation = { fix ->
                    onProvisionalLocation(fix.toSuccessResult())
                },
            )
        ) {
            is LocationProviderOutcome.Fix -> outcome.location.toSuccessResult()
            LocationProviderOutcome.PermissionDenied -> CurrentLocationResult.PermissionDenied
            LocationProviderOutcome.Unavailable -> CurrentLocationResult.Unavailable
        }
    }

    private fun discoverEnabledProviders(): ProviderDiscovery {
        val enabledProviders = mutableListOf<String>()
        var permissionDenied = false

        PROVIDERS_IN_PRIORITY_ORDER.forEach { provider ->
            try {
                if (
                    LocationManagerCompat.hasProvider(locationManager, provider) &&
                    locationManager.isProviderEnabled(provider)
                ) {
                    enabledProviders += provider
                }
            } catch (_: SecurityException) {
                permissionDenied = true
            } catch (_: IllegalArgumentException) {
                // The provider disappeared or is not supported by this device.
            }
        }

        return ProviderDiscovery(
            providers = enabledProviders,
            permissionDenied = permissionDenied,
        )
    }

    @SuppressLint("MissingPermission")
    private fun discoverEligibleCachedFixes(providers: List<String>): CachedFixDiscovery {
        val fixes = mutableListOf<LocationFix>()
        var permissionDenied = false
        val nowElapsedRealtimeNanos = elapsedRealtimeNanos()

        providers.forEach { provider ->
            try {
                locationManager.getLastKnownLocation(provider)
                    ?.toLocationFix(provider)
                    ?.takeIf { fix -> fix.isEligibleCachedFix(nowElapsedRealtimeNanos) }
                    ?.let(fixes::add)
            } catch (_: SecurityException) {
                permissionDenied = true
            } catch (_: IllegalArgumentException) {
                // The provider disappeared while its cache was being inspected.
            }
        }

        return CachedFixDiscovery(fixes = fixes, permissionDenied = permissionDenied)
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestCurrentFix(provider: String): LocationProviderOutcome =
        suspendCancellableCoroutine { continuation ->
            val cancellationSignal = CancellationSignal()
            continuation.invokeOnCancellation { cancellationSignal.cancel() }

            try {
                LocationManagerCompat.getCurrentLocation(
                    locationManager,
                    provider,
                    cancellationSignal,
                    callbackExecutor,
                ) { location ->
                    if (continuation.isActive) {
                        continuation.resume(
                            if (location == null) {
                                LocationProviderOutcome.Unavailable
                            } else {
                                LocationProviderOutcome.Fix(
                                    location.toLocationFix(provider),
                                )
                            },
                        )
                    }
                }
            } catch (_: SecurityException) {
                if (continuation.isActive) {
                    continuation.resume(LocationProviderOutcome.PermissionDenied)
                }
            } catch (_: IllegalArgumentException) {
                if (continuation.isActive) {
                    continuation.resume(LocationProviderOutcome.Unavailable)
                }
            } catch (_: OperationCanceledException) {
                if (continuation.isActive) {
                    continuation.resume(LocationProviderOutcome.Unavailable)
                }
            }
        }

    private data class ProviderDiscovery(
        val providers: List<String>,
        val permissionDenied: Boolean,
    )

    private data class CachedFixDiscovery(
        val fixes: List<LocationFix>,
        val permissionDenied: Boolean,
    )

    private companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 5_000L
        const val DEFAULT_REFINEMENT_WINDOW_MILLIS = 750L
        val DIRECT_EXECUTOR = Executor { command -> command.run() }
    }
}

private const val FUSED_PROVIDER = "fused"
private const val MAX_CACHED_ACCURACY_METERS = 100f
private const val MAX_CACHED_AGE_NANOS = 10_000_000_000L

internal val PROVIDERS_IN_PRIORITY_ORDER = listOf(
    FUSED_PROVIDER,
    LocationManager.GPS_PROVIDER,
    LocationManager.NETWORK_PROVIDER,
)

private val PROVIDER_PRIORITY = PROVIDERS_IN_PRIORITY_ORDER
    .withIndex()
    .associate { (index, provider) -> provider to index }

private fun providerPriority(provider: String): Int =
    PROVIDER_PRIORITY[provider] ?: Int.MAX_VALUE

private fun Location.toLocationFix(provider: String): LocationFix =
    LocationFix(
        provider = provider,
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = accuracy.takeIf { hasAccuracy() && it.isFinite() && it >= 0f },
        capturedAtMillis = time,
        elapsedRealtimeNanos = elapsedRealtimeNanos,
    )
