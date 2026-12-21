package com.hsk.transitboard.data.credentials

import com.hsk.transitboard.traffic.live.TrafficCredentials

/** Accept a complete second set only when no existing provider value would change. */
internal fun TrafficCredentials.withAdditionalKeys(extra: TrafficCredentials): TrafficCredentials {
    require(seoulBus.isNotBlank() && this == TrafficCredentials(seoulBus = seoulBus))
    require(extra.seoulBus.isEmpty())
    val keys = listOf(extra.publicData, extra.seoulOpenData, extra.seoulSubway, extra.its)
    require(keys.all { key -> key.length in 1..1024 && key.all { it.code in 33..126 } })
    return extra.copy(seoulBus = seoulBus)
}
