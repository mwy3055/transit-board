package com.hsk.transitboard.traffic

import java.util.TimeZone
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TrafficDisplayTimeTest {
    private fun withDeviceZone(id: String, verify: () -> Unit) {
        val original = TimeZone.getDefault()
        try { TimeZone.setDefault(TimeZone.getTimeZone(id)); verify() }
        finally { TimeZone.setDefault(original) }
    }
    @Test fun utcDeviceStillDisplaysKoreanReceiptTime() = withDeviceZone("UTC") {
        // 2026-11-03 13:30 UTC = 22:30 KST
        assertEquals("11.03 22:30", formatTrafficTimeKst(1793712600000L))
    }
    @Test fun overseasDeviceDoesNotChangeTheDisplayedDate() = withDeviceZone("America/Los_Angeles") {
        // Midnight in Korea is still the previous calendar date in UTC and Los Angeles.
        assertEquals("01.01 00:00", formatTrafficTimeKst(1767193200000L))
    }
    @Test fun resultsDoNotDependOnAFormatterCreatedInAPreviousDeviceZone() {
        withDeviceZone("UTC") { assertEquals("01.01 00:00", formatTrafficTimeKst(1767193200000L)) }
        withDeviceZone("Asia/Seoul") { assertEquals("01.01 00:00", formatTrafficTimeKst(1767193200000L)) }
    }
}
