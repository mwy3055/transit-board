package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import org.w3c.dom.Element

// The Seoul bus API currently serves HTTP. Keep credentials on the original host.
internal const val SEOUL_BUS_API = "http://ws.bus.go.kr/api/rest"
internal const val SEOUL_METROPOLITAN_ROUTE_TYPE = "6"

internal fun Element.text(tagName: String): String? =
    getElementsByTagName(tagName).item(0)?.textContent?.trim()?.takeIf(String::isNotBlank)

internal fun Element.seoulRemainingSeats(index: Int): Int? {
    // The API spells the discriminator "rerdie". Other combinations report
    // passengers on board or a crowding level, not the number of empty seats.
    if (text("routeType") != SEOUL_METROPOLITAN_ROUTE_TYPE || text("rerdie_Div$index") != "2") return null
    return text("reride_Num$index")?.toIntOrNull()?.takeIf { it >= 0 }
}

internal fun seoulBusClient() = HttpClient(OkHttp) {
    followRedirects = false
    engine {
        config {
            followRedirects(false)
            followSslRedirects(false)
            retryOnConnectionFailure(false)
        }
    }
    install(HttpTimeout) {
        connectTimeoutMillis = 8_000
        requestTimeoutMillis = 15_000
    }
}
