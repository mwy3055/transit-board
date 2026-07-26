package com.hsk.transitboard

import com.hsk.transitboard.data.bus.SavedTransitPairRepository
import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitRouteCandidate
import com.hsk.transitboard.data.bus.TransitSearchRepository
import com.hsk.transitboard.data.bus.TransitStopCandidate
import com.hsk.transitboard.data.bus.toStopIdentityKey
import com.hsk.transitboard.data.bus.toStopKeys
import com.hsk.transitboard.data.bus.toTransitCityKey
import com.hsk.transitboard.data.bus.toSavedTransitPairKeys
import kotlinx.coroutines.CancellationException

internal data class StopLocationBackfillResult(
    val resolvedStopCount: Int,
    val unresolvedStopCount: Int,
    val failedRouteCount: Int,
)

internal suspend fun backfillMissingStopLocations(
    pairs: List<SavedTransitRouteStopPair>,
    searchRepository: TransitSearchRepository,
    savedPairRepository: SavedTransitPairRepository,
): StopLocationBackfillResult {
    val unresolvedGroups = pairs
        .groupBy { pair ->
            pair.stop.toStopIdentityKey(pair.stopCity.toTransitCityKey())
        }
        .filterValues { stopPairs -> stopPairs.any { it.stopLocation == null } }
    if (unresolvedGroups.isEmpty()) {
        return StopLocationBackfillResult(
            resolvedStopCount = 0,
            unresolvedStopCount = 0,
            failedRouteCount = 0,
        )
    }

    val routeStopsByKey = mutableMapOf<String, List<TransitStopCandidate>>()
    val failedRouteKeys = mutableSetOf<String>()
    var resolvedStopCount = 0

    unresolvedGroups.forEach groupLoop@{ (stopIdentityKey, stopPairs) ->
        val existingLocation = stopPairs.firstNotNullOfOrNull { it.stopLocation }
        if (existingLocation != null) {
            val representative = stopPairs.maxBy { pair ->
                pair.stop.toStopKeys(pair.stopCity.toTransitCityKey()).size
            }
            try {
                savedPairRepository.updateStopLocation(
                    stopCity = representative.stopCity,
                    stop = representative.stop,
                    stopLocation = existingLocation,
                )
                resolvedStopCount += 1
                return@groupLoop
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Throwable) {
                // Retry below with provider data in case the persistence failure was transient.
            }
        }

        var resolved = false
        stopPairs
            .sortedWith(compareBy<SavedTransitRouteStopPair> { it.sortOrder }.thenBy { it.id })
            .forEach routeLoop@{ pair ->
                if (resolved) {
                    return@routeLoop
                }

                val routeKey = pair.pair.toSavedTransitPairKeys().routeKey
                val routeStops = when {
                    routeStopsByKey.containsKey(routeKey) -> routeStopsByKey.getValue(routeKey)
                    routeKey in failedRouteKeys -> emptyList()
                    else -> try {
                        searchRepository.getStopsForRoute(
                            TransitRouteCandidate(
                                city = pair.routeCity,
                                route = pair.route,
                            ),
                        ).also { candidates ->
                            routeStopsByKey[routeKey] = candidates
                        }
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (_: Throwable) {
                        failedRouteKeys += routeKey
                        emptyList()
                    }
                }

                val matchingStop = routeStops.firstOrNull { candidate ->
                    candidate.stop.toStopIdentityKey(candidate.city.toTransitCityKey()) ==
                        stopIdentityKey && candidate.stopLocation != null
                } ?: return@routeLoop

                val stopLocation = matchingStop.stopLocation ?: return@routeLoop
                try {
                    savedPairRepository.updateStopLocation(
                        stopCity = matchingStop.city,
                        stop = matchingStop.stop,
                        stopLocation = stopLocation,
                    )
                    resolved = true
                    resolvedStopCount += 1
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Throwable) {
                    failedRouteKeys += routeKey
                }
            }
    }

    return StopLocationBackfillResult(
        resolvedStopCount = resolvedStopCount,
        unresolvedStopCount = unresolvedGroups.size - resolvedStopCount,
        failedRouteCount = failedRouteKeys.size,
    )
}
