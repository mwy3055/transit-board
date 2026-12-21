package com.hsk.transitboard.traffic.live

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.w3c.dom.Element
import org.xml.sax.InputSource

/** Credentials are chosen by each adapter, never reused across providers. No logging or redirects. */
fun interface TrafficTransport {
    suspend fun get(url: String, parameters: Map<String, String>): String
}
class KtorTrafficTransport : TrafficTransport, java.io.Closeable {
    private val client = HttpClient(OkHttp) {
        followRedirects = false
        engine { config {
            retryOnConnectionFailure(false)
            followRedirects(false)
            followSslRedirects(false)
        } }
        install(HttpTimeout) { requestTimeoutMillis = 20_000; connectTimeoutMillis = 8_000 }
    }
    override fun close() { client.close() }
    override suspend fun get(url: String, parameters: Map<String, String>): String {
        val response = client.get(url) { parameters.forEach { (key, value) -> parameter(key, value) } }
        check(response.status.value in 200..299) { "교통정보 서버가 응답하지 않습니다." }
        return response.bodyAsText().also { check(it.length <= 8_000_000) }
    }
}
@Serializable
data class TrafficCredentials(
    val seoulBus: String = "",
    val publicData: String = "",
    val seoulOpenData: String = "",
    val its: String = "",
    val seoulSubway: String = "",
) {
    override fun toString(): String = "TrafficCredentials(redacted)"
}
internal fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: error("응답 형식을 확인할 수 없습니다.")
internal fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonElement?.rows(): List<JsonObject> = when (this) {
    null, JsonNull -> emptyList()
    is JsonArray -> map { it.obj() }
    is JsonObject -> listOf(this)
    is JsonPrimitive -> if (contentOrNull.isNullOrBlank()) emptyList() else error("응답 형식 오류")
}
internal fun parseObject(body: String): JsonObject = Json.parseToJsonElement(body).obj()
internal fun xml(body: String): Element {
    val factory = DocumentBuilderFactory.newInstance()
    factory.isExpandEntityReferences = false
    // Android and the JVM support different subsets; rejecting DOCTYPE before parsing is mandatory.
    require(!body.contains("<!DOCTYPE", ignoreCase = true) && !body.contains("<!ENTITY", ignoreCase = true))
    runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    return factory.newDocumentBuilder().parse(InputSource(StringReader(body))).documentElement
}
internal fun Element.text(key: String): String = getElementsByTagName(key).item(0)?.textContent?.trim().orEmpty()
internal fun Element.rows(key: String): List<Element> =
    getElementsByTagName(key).let { nodes -> List(nodes.length) { nodes.item(it) as Element } }
internal suspend fun <T> safeQuery(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) { throw cancelled
 } catch (failure: Exception) {
    val tls = generateSequence<Throwable>(failure) { it.cause }.take(8).any { it is javax.net.ssl.SSLException }
    Result.failure(if (tls) TrafficTlsFailure() else IllegalStateException("정보를 조회하지 못했습니다."))
}
internal class TrafficTlsFailure : IllegalStateException("서버와 보안 연결을 확인하지 못했습니다.")
