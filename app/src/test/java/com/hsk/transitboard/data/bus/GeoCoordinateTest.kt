package com.hsk.transitboard.data.bus

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class GeoCoordinateTest {
    @Test
    fun `creates coordinate when both WGS84 values are valid`() {
        assertEquals(
            GeoCoordinate(latitude = 37.5665, longitude = 126.9780),
            geoCoordinateOrNull(latitude = 37.5665, longitude = 126.9780),
        )
    }

    @Test
    fun `returns null when either coordinate is missing or outside WGS84 range`() {
        assertNull(geoCoordinateOrNull(latitude = null, longitude = 126.9780))
        assertNull(geoCoordinateOrNull(latitude = 37.5665, longitude = null))
        assertNull(geoCoordinateOrNull(latitude = 91.0, longitude = 126.9780))
        assertNull(geoCoordinateOrNull(latitude = 37.5665, longitude = 181.0))
        assertNull(geoCoordinateOrNull(latitude = Double.NaN, longitude = 126.9780))
    }

    @Test
    fun `rejects invalid coordinates at the public model boundary`() {
        assertThrows(IllegalArgumentException::class.java) {
            GeoCoordinate(latitude = Double.POSITIVE_INFINITY, longitude = 126.9780)
        }
    }
}
