package com.hsk.transitboard.data.bus

import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

class CompositeTransitSearchRepository(
    private val primary: TransitSearchRepository,
    private val gyeonggiRepository: TransitSearchRepository? = null,
    private val incheonRepository: TransitSearchRepository? = null,
    private val supplementalTimeoutMillis: Long = DEFAULT_SUPPLEMENTAL_TIMEOUT_MILLIS,
) : TransitSearchRepository {
    init {
        require(supplementalTimeoutMillis > 0) { "supplementalTimeoutMillis must be greater than 0." }
    }

    private val enrichmentSlots = Semaphore(4)

    override suspend fun search(input: String): TransitSearchResults = coroutineScope {
        val supplementalRoutesDeferred = listOfNotNull(gyeonggiRepository, incheonRepository)
            .map { repository ->
                async { repository.searchRoutesSafely(input) }
            }

        val primaryResults = primary.search(input)
        val enrichedPrimaryRoutes = primaryResults.routes.map { route ->
            async { enrichRoute(route) }
        }.awaitAll()
        val primaryRouteKeys = enrichedPrimaryRoutes.map { route -> route.routeNumberKey() }.toSet()
        val supplementalRoutes = supplementalRoutesDeferred.awaitAll()
            .flatten()
            .filterNot { route -> route.routeNumberKey() in primaryRouteKeys }

        TransitSearchResults(
            routes = (enrichedPrimaryRoutes + supplementalRoutes)
                .distinctBy { route -> route.deduplicationKey() }
                .sortedByRouteRelevance(input),
            stops = primaryResults.stops,
        )
    }

    override suspend fun getStopsForRoute(route: TransitRouteCandidate): List<TransitStopCandidate> =
        routeSource(route)?.getStopsForRoute(route).orEmpty()

    override suspend fun getRoutePositions(route: TransitRouteCandidate): List<RouteBusPosition>? =
        routeSource(route)?.getRoutePositions(route)

    // Enriched routes may carry several IDs. Orders must come from the same feed as the stops.
    private fun routeSource(route: TransitRouteCandidate): TransitSearchRepository? = with(route.route.providerIds) {
        when {
            seoulBusRouteId.hasText() -> primary
            gbisRouteId.hasText() -> gyeonggiRepository
            tagoRouteId.hasText() -> incheonRepository
            else -> primary
        }
    }

    override suspend fun getRoutesForStop(stop: TransitStopCandidate): List<TransitRouteCandidate> =
        getRouteOptionsForStop(stop).map { option -> option.route }

    override suspend fun getRouteOptionsForStop(stop: TransitStopCandidate): List<TransitRouteAtStop> = coroutineScope {
        primary.getRouteOptionsForStop(stop).map { option ->
            async { option.copy(route = enrichRoute(option.route)) }
        }.awaitAll()
    }

    private suspend fun enrichRoute(route: TransitRouteCandidate): TransitRouteCandidate {
        val routeType = route.route.routeType ?: return route
        if (routeType.provider != BusDataProvider.SEOUL) {
            return route
        }

        val repository = when (routeType.code.trim()) {
            SEOUL_GYEONGGI_ROUTE_TYPE -> gyeonggiRepository
            SEOUL_INCHEON_ROUTE_TYPE -> incheonRepository
            else -> null
        } ?: return route

        val regionalMatch = try {
            withTimeoutOrNull(supplementalTimeoutMillis) {
                enrichmentSlots.withPermit {
                    repository.search(route.routeNumberKey()).routes.bestMatchFor(route)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return route

        return route.copy(
            route = route.route.copy(
                providerIds = route.route.providerIds.merge(regionalMatch.route.providerIds),
                routeType = regionalMatch.route.routeType ?: route.route.routeType,
            ),
        )
    }

    private suspend fun TransitSearchRepository.searchRoutesSafely(input: String): List<TransitRouteCandidate> =
        try {
            withTimeoutOrNull(supplementalTimeoutMillis) {
                search(input).routes
            }.orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }

    private fun List<TransitRouteCandidate>.bestMatchFor(
        route: TransitRouteCandidate,
    ): TransitRouteCandidate? {
        val targetRouteNumber = route.routeNumberKey()
        val routeRegionHint = route.registrationRegionHint()
        val targetSection = route.displayName.routeSectionKey()

        return filter { candidate -> candidate.routeNumberKey() == targetRouteNumber }
            .maxByOrNull { candidate ->
                var score = 0
                val candidateCityText = candidate.city.displayName + " " + candidate.city.normalizedName
                if (routeRegionHint != null && candidateCityText.contains(routeRegionHint, ignoreCase = true)) {
                    score += 4
                }
                val candidateSection = candidate.displayName.routeSectionKey()
                if (targetSection != null && candidateSection != null && targetSection == candidateSection) {
                    score += 3
                }
                if (candidate.route.routeType != null) {
                    score += 2
                }
                if (candidate.route.providerIds.gbisRouteId.hasText() || candidate.route.providerIds.tagoRouteId.hasText()) {
                    score += 1
                }
                score
            }
    }

    private fun ProviderRouteIds.merge(other: ProviderRouteIds): ProviderRouteIds =
        ProviderRouteIds(
            tagoRouteId = tagoRouteId ?: other.tagoRouteId,
            seoulBusRouteId = seoulBusRouteId ?: other.seoulBusRouteId,
            gbisRouteId = gbisRouteId ?: other.gbisRouteId,
        )

    private fun TransitRouteCandidate.deduplicationKey(): String {
        val providerId = route.providerIds.seoulBusRouteId
            ?: route.providerIds.gbisRouteId
            ?: route.providerIds.tagoRouteId
        return providerId ?: "${city.normalizedName}:${routeNumberKey()}:${displayName.routeSectionKey().orEmpty()}"
    }

    private fun TransitRouteCandidate.registrationRegionHint(): String? {
        val trimmedRouteNumber = route.routeNumber.value.trim()
        val match = HANGUL_ROUTE_REGION_SUFFIX.find(trimmedRouteNumber) ?: return null
        val prefix = trimmedRouteNumber.removeSuffix(match.value)
        return match.value.takeIf { prefix.any(Char::isDigit) }
    }

    private fun TransitRouteCandidate.routeNumberKey(): String =
        route.routeNumber.value.routeSearchKey()

    private fun List<TransitRouteCandidate>.sortedByRouteRelevance(input: String): List<TransitRouteCandidate> {
        val queryKey = input.routeSearchKey()
        if (queryKey.isBlank()) {
            return this
        }

        return mapIndexed { index, route ->
            ScoredRoute(
                route = route,
                sortKey = route.routeRelevanceSortKey(queryKey, index),
            )
        }
            .sortedWith(
                compareBy<ScoredRoute>(
                    { it.sortKey.exactMatchRank },
                    { it.sortKey.distance },
                    { it.sortKey.lengthDifference },
                    { it.sortKey.matchIndex },
                    { it.sortKey.nonNumericRank },
                    { it.sortKey.originalIndex },
                ),
            )
            .map { scoredRoute -> scoredRoute.route }
    }

    private fun TransitRouteCandidate.routeRelevanceSortKey(
        queryKey: String,
        originalIndex: Int,
    ): RouteRelevanceSortKey {
        val routeKey = routeNumberKey()
        val matchIndex = routeKey.indexOf(queryKey).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE

        return RouteRelevanceSortKey(
            exactMatchRank = if (routeKey == queryKey) 0 else 1,
            distance = routeKey.levenshteinDistanceTo(queryKey),
            lengthDifference = abs(routeKey.length - queryKey.length),
            matchIndex = matchIndex,
            nonNumericRank = if (queryKey.isDigitsOnly() && !routeKey.isDigitsOnly()) 1 else 0,
            originalIndex = originalIndex,
        )
    }

    private fun String.routeSearchKey(): String {
        val compact = trim()
            .replace(" ", "")
            .uppercase()
        val withoutRegionSuffix = compact.withoutTrailingRegionSuffix()
        return withoutRegionSuffix.withoutLeadingZeroesIfNumeric()
    }

    private fun String.withoutTrailingRegionSuffix(): String {
        val match = HANGUL_ROUTE_REGION_SUFFIX.find(this) ?: return this
        val prefix = removeSuffix(match.value)
        return if (prefix.any(Char::isDigit)) prefix else this
    }

    private fun String.levenshteinDistanceTo(other: String): Int {
        if (isEmpty()) {
            return other.length
        }
        if (other.isEmpty()) {
            return length
        }

        var previous = IntArray(other.length + 1) { index -> index }
        var current = IntArray(other.length + 1)

        for (sourceIndex in indices) {
            current[0] = sourceIndex + 1
            for (targetIndex in other.indices) {
                val substitutionCost = if (this[sourceIndex] == other[targetIndex]) 0 else 1
                current[targetIndex + 1] = minOf(
                    current[targetIndex] + 1,
                    previous[targetIndex + 1] + 1,
                    previous[targetIndex] + substitutionCost,
                )
            }

            val nextPrevious = previous
            previous = current
            current = nextPrevious
        }

        return previous[other.length]
    }

    private fun String.isDigitsOnly(): Boolean =
        isNotEmpty() && all(Char::isDigit)

    private fun String.routeSectionKey(): String? =
        substringAfter("(", missingDelimiterValue = "")
            .substringBeforeLast(")", missingDelimiterValue = "")
            .replace(" ", "")
            .takeIf(String::isNotBlank)

    private fun String?.hasText(): Boolean =
        !isNullOrBlank()

    private data class ScoredRoute(
        val route: TransitRouteCandidate,
        val sortKey: RouteRelevanceSortKey,
    )

    private data class RouteRelevanceSortKey(
        val exactMatchRank: Int,
        val distance: Int,
        val lengthDifference: Int,
        val matchIndex: Int,
        val nonNumericRank: Int,
        val originalIndex: Int,
    )

    private companion object {
        const val SEOUL_INCHEON_ROUTE_TYPE = "7"
        const val SEOUL_GYEONGGI_ROUTE_TYPE = "8"
        const val DEFAULT_SUPPLEMENTAL_TIMEOUT_MILLIS = 3_000L
        val HANGUL_ROUTE_REGION_SUFFIX = Regex("[\uAC00-\uD7A3]+$")
    }
}
