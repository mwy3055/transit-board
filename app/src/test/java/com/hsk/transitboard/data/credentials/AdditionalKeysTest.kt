package com.hsk.transitboard.data.credentials

import com.hsk.transitboard.traffic.live.TrafficCredentials
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class AdditionalKeysTest {
    private val original = TrafficCredentials(seoulBus = "bus-test")
    private val extra = TrafficCredentials(
        publicData = "public-test+/=",
        seoulOpenData = "open-test",
        seoulSubway = "subway-test",
        its = "its-test",
    )

    @Test fun preservesBusAndMapsTheFourAdditionalProviders() {
        val input = Json.decodeFromString<TrafficCredentials>(
            """{"its":"its-test","seoulOpenData":"open-test","publicData":"public-test+/=","seoulSubway":"subway-test"}""",
        )
        val merged = original.withAdditionalKeys(input)
        assertEquals(extra.copy(seoulBus = original.seoulBus), merged)
        assertFalse(merged.toString().contains("-test"))
    }

    @Test fun rejectsExistingValuesAndAttemptsToReplaceTheBusKey() {
        assertThrows(IllegalArgumentException::class.java) { original.withAdditionalKeys(extra.copy(seoulBus = "other")) }
        assertThrows(IllegalArgumentException::class.java) { original.copy(its = "saved").withAdditionalKeys(extra) }
        assertThrows(IllegalArgumentException::class.java) { original.withAdditionalKeys(extra).withAdditionalKeys(extra) }
        assertThrows(IllegalArgumentException::class.java) { TrafficCredentials().withAdditionalKeys(extra) }
    }

    @Test fun rejectsIncompleteAndMalformedSetsAsAUnit() {
        for (invalid in listOf(
            extra.copy(publicData = ""),
            extra.copy(seoulOpenData = " "),
            extra.copy(seoulSubway = "invalid\nvalue"),
            extra.copy(its = "x".repeat(1025)),
        )) {
            assertThrows(IllegalArgumentException::class.java) { original.withAdditionalKeys(invalid) }
        }
    }
}
