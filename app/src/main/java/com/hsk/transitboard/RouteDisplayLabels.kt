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

internal data class RouteCandidateDisplayText(
    val label: String,
    val secondary: String?,
)

internal data class RoutePickerHeaderText(
    val routeNumber: String,
    val region: String,
    val routeSummary: String?,
)

internal fun routeCandidateDisplayTexts(routes: List<TransitRouteCandidate>): List<RouteCandidateDisplayText> {
    val routeLabels = routeCandidateLabels(routes)
    return routes.mapIndexed { index, candidate ->
        val label = candidate.routeDestinationText() ?: candidate.city.displayName
        val secondary = listOfNotNull(
            routeLabelDisambiguation(routeLabels[index]),
            candidate.city.displayName,
        )
            .firstOrNull { text -> text.isNotBlank() && text != label }

        RouteCandidateDisplayText(
            label = label,
            secondary = secondary,
        )
    }
}

internal fun routeSearchResultDisplayTexts(routes: List<TransitRouteCandidate>): List<RouteCandidateDisplayText> {
    val routeLabels = routeCandidateLabels(routes)
    return routes.mapIndexed { index, candidate ->
        val label = candidate.routeDetailText() ?: candidate.city.displayName
        val secondary = listOfNotNull(
            routeLabelDisambiguation(routeLabels[index]),
            candidate.city.displayName,
        )
            .firstOrNull { text -> text.isNotBlank() && text != label }

        RouteCandidateDisplayText(
            label = label,
            secondary = secondary,
        )
    }
}

internal fun routePickerHeaderText(route: TransitRouteCandidate): RoutePickerHeaderText {
    val parts = routeLabelParts(route.route.routeNumber.value)
    return RoutePickerHeaderText(
        routeNumber = parts.routeNumber,
        region = parts.registrationRegion ?: route.city.displayName,
        routeSummary = route.routeDetailText(),
    )
}

internal fun routeDisplayNumber(routeNumber: String): String =
    routeLabelParts(routeNumber).routeNumber

private fun TransitRouteCandidate.routeDestinationText(): String? {
    val detail = routeDetailText() ?: return null
    return detail
        .substringAfterLast(DISPLAY_ROUTE_DIRECTION_SEPARATOR)
        .removeSuffix("방면")
        .trim()
        .takeIf(String::isNotBlank)
}

private fun TransitRouteCandidate.routeDetailText(): String? {
    val displayName = displayName.trim()
    val routeNumbers = listOf(
        route.routeNumber.value.trim(),
        routeDisplayNumber(route.routeNumber.value),
    )
        .filter(String::isNotBlank)
        .distinct()
        .sortedByDescending(String::length)

    val displayNameWithoutRouteNumber = routeNumbers.firstNotNullOfOrNull { routeNumber ->
        when {
            displayName == "${routeNumber}번" -> ""
            displayName.startsWith(routeNumber) -> displayName.removePrefix(routeNumber).trim()
            else -> null
        }
    } ?: return null

    return displayNameWithoutRouteNumber
        .removeSurrounding("(", ")")
        .trim()
        .toDisplayRouteDirection()
        .takeIf(String::isNotBlank)
}

private fun String.toDisplayRouteDirection(): String =
    replace(Regex("\\s*->\\s*"), " $DISPLAY_ROUTE_DIRECTION_SEPARATOR ")

private fun routeLabelDisambiguation(routeLabel: String): String? {
    val openIndex = routeLabel.indexOf('(')
    val closeIndex = routeLabel.lastIndexOf(')')
    if (openIndex < 0 || closeIndex <= openIndex) {
        return null
    }

    return routeLabel
        .substring(openIndex + 1, closeIndex)
        .trim()
        .takeIf(String::isNotBlank)
}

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

private const val DISPLAY_ROUTE_DIRECTION_SEPARATOR = "↔"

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
