package com.hsk.transitboard.traffic.live

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** A typed response envelope avoids ambiguous operator resolution in Android's Kotlin analyzer. */
internal fun readResponseBody(text: String): JsonObject {
    val parsed: JsonObject = Json.parseToJsonElement(text) as? JsonObject ?: error("교통정보 응답 형식 오류")
    val response: JsonElement = parsed.getValue("response")
    return response as? JsonObject ?: error("교통정보 응답 형식 오류")
}
