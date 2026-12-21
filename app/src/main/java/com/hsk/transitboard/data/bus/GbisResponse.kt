package com.hsk.transitboard.data.bus

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

private const val SUCCESS_CODE = "0"
private const val NO_RESULT_CODE = "4"
private val gbisJson = Json { ignoreUnknownKeys = true }

internal fun parseGbisItems(responseText: String, itemKey: String): List<JsonObject> {
    val root = try {
        gbisJson.parseToJsonElement(responseText).jsonObject
    } catch (exception: IllegalArgumentException) {
        throw parseFailure("GBIS response was not a JSON object.", exception)
    }

    val response = root["response"] as? JsonObject ?: root
    val header = response["msgHeader"] as? JsonObject
        ?: throw parseFailure("GBIS response does not contain msgHeader.")
    val resultCode = header.gbisText("resultCode")
        ?: throw parseFailure("GBIS response does not contain resultCode.")
    val resultMessage = header.gbisText("resultMessage").orEmpty()

    if (resultCode == NO_RESULT_CODE) return emptyList()
    if (resultCode != SUCCESS_CODE) {
        throw BusStopDataException(
            reason = BusStopDataException.Reason.ApiRejected(BusDataProvider.GBIS, resultCode, resultMessage),
            message = "GBIS rejected the request: $resultCode $resultMessage",
        )
    }

    val body = response["msgBody"] as? JsonObject ?: return emptyList()
    return when (val items = body[itemKey]) {
        is JsonObject -> listOf(items)
        is JsonArray -> items.filterIsInstance<JsonObject>()
        else -> emptyList()
    }
}

internal fun JsonObject.gbisText(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)

private fun parseFailure(message: String, cause: Throwable? = null): BusStopDataException =
    BusStopDataException(BusStopDataException.Reason.Parse(BusDataProvider.GBIS), message, cause)
