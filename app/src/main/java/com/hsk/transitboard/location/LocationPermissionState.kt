package com.hsk.transitboard.location

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

enum class LocationPermissionState {
    NotRequested,
    Precise,
    Approximate,
    ApproximateBlocked,
    Denied,
    Blocked,
}

fun resolveLocationPermissionState(
    context: Context,
    activity: Activity,
    permissionRequestCount: Int,
): LocationPermissionState = determineLocationPermissionState(
    fineGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED,
    coarseGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED,
    permissionRequestCount = permissionRequestCount,
    shouldShowFineRationale = ActivityCompat.shouldShowRequestPermissionRationale(
        activity,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ),
    shouldShowCoarseRationale = ActivityCompat.shouldShowRequestPermissionRationale(
        activity,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ),
)

internal fun determineLocationPermissionState(
    fineGranted: Boolean,
    coarseGranted: Boolean,
    permissionRequestCount: Int,
    shouldShowFineRationale: Boolean,
    shouldShowCoarseRationale: Boolean,
): LocationPermissionState {
    require(permissionRequestCount >= 0) { "permissionRequestCount cannot be negative" }
    return when {
        fineGranted -> LocationPermissionState.Precise
        coarseGranted &&
            permissionRequestCount >= MAX_RUNTIME_PERMISSION_REQUESTS ->
            LocationPermissionState.ApproximateBlocked

        coarseGranted -> LocationPermissionState.Approximate
        permissionRequestCount == 0 -> LocationPermissionState.NotRequested
        permissionRequestCount >= MAX_RUNTIME_PERMISSION_REQUESTS -> LocationPermissionState.Blocked
        shouldShowFineRationale || shouldShowCoarseRationale -> LocationPermissionState.Denied
        else -> LocationPermissionState.Denied
    }
}

private const val MAX_RUNTIME_PERMISSION_REQUESTS = 2
