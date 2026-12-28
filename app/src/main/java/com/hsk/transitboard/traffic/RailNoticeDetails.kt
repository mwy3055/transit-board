package com.hsk.transitboard.traffic

enum class RailNoticeStatus { DELAY, SUSPENDED, BYPASS, RESUMED, OTHER }

data class RailNoticeDetails(
    val status: RailNoticeStatus,
    val scope: String,
    val showInOverview: Boolean,
    val publicationId: TransitIdentity,
)
