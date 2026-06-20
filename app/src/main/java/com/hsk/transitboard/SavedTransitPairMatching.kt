package com.hsk.transitboard

import com.hsk.transitboard.data.bus.SavedTransitRouteStopPair
import com.hsk.transitboard.data.bus.TransitRouteStopPair
import com.hsk.transitboard.data.bus.toSavedTransitPairKeys

internal fun findSavedTransitPair(
    savedPairs: List<SavedTransitRouteStopPair>,
    candidate: TransitRouteStopPair,
): SavedTransitRouteStopPair? {
    val candidateKeys = candidate.toSavedTransitPairKeys()
    return savedPairs.firstOrNull { savedPair ->
        val savedKeys = savedPair.pair.toSavedTransitPairKeys()
        savedKeys.stopKey == candidateKeys.stopKey &&
            savedKeys.routeKey == candidateKeys.routeKey
    }
}
