package com.hsk.transitboard.traffic

/** User-requested refresh may bypass reuse, but it must not bypass provider request budgets. */
interface ExplicitJourneyTrafficRefresh {
    suspend fun queryFresh(journey: SavedJourney): JourneyTrafficReport
}
