package com.hsk.transitboard.data.bus

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout

// The Seoul bus API currently serves HTTP. Keep credentials on the original host.
internal const val SEOUL_BUS_API = "http://ws.bus.go.kr/api/rest"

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
