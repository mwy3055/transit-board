package com.hsk.transitboard

import com.hsk.transitboard.data.bus.TransitRouteCandidate

internal fun routeCandidateLabels(routes: List<TransitRouteCandidate>): List<String> {
    val routeLabelParts = routes.map { candidate ->
        candidate to routeLabelParts(candidate.route.routeNumber.value)
    }
    val routeNumbersWithDifferentCities = routeLabelParts
        .groupBy { (_, parts) -> parts.routeNumber }
        .filterValues { candidates ->
            candidates
                .map { (candidate, parts) ->
                    parts.registrationRegion ?: candidate.city.normalizedName.trim().lowercase()
                }
                .distinct()
                .size > 1
        }
        .keys

    return routeLabelParts.map { (candidate, parts) ->
        val routeNumber = parts.routeNumber
        if (routeNumber in routeNumbersWithDifferentCities) {
            "$routeNumber (${parts.registrationRegion ?: candidate.city.displayName})"
        } else {
            routeNumber
        }
    }
}

internal fun routeDisplayNumber(routeNumber: String): String =
    routeLabelParts(routeNumber).routeNumber

private fun routeLabelParts(routeNumber: String): RouteLabelParts {
    val trimmedRouteNumber = routeNumber.trim()
    val registrationRegion = RouteRegistrationRegions.firstOrNull { region ->
        trimmedRouteNumber.length > region.length &&
            trimmedRouteNumber.endsWith(region) &&
            trimmedRouteNumber.dropLast(region.length).any(Char::isDigit)
    }

    return if (registrationRegion == null) {
        RouteLabelParts(routeNumber = trimmedRouteNumber, registrationRegion = null)
    } else {
        RouteLabelParts(
            routeNumber = trimmedRouteNumber.dropLast(registrationRegion.length).trim(),
            registrationRegion = registrationRegion,
        )
    }
}

private data class RouteLabelParts(
    val routeNumber: String,
    val registrationRegion: String?,
)

private val RouteRegistrationRegions = listOf(
    "가평",
    "고양",
    "과천",
    "광명",
    "광주",
    "구리",
    "군포",
    "김포",
    "남양주",
    "동두천",
    "부천",
    "성남",
    "수원",
    "시흥",
    "안산",
    "안성",
    "안양",
    "양주",
    "양평",
    "여주",
    "연천",
    "오산",
    "용인",
    "의왕",
    "의정부",
    "이천",
    "인천",
    "파주",
    "평택",
    "포천",
    "하남",
    "화성",
)
