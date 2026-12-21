package com.hsk.transitboard.traffic

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Korean feeds and their receipt labels use the same explicit zone, even when travelling. */
internal fun formatTrafficTimeKst(millis: Long): String =
    SimpleDateFormat("MM.dd HH:mm", Locale.KOREA).apply {
        timeZone = TimeZone.getTimeZone("Asia/Seoul")
    }.format(Date(millis))
