@file:JvmName("TrafficJourneyKt")

package com.hsk.transitboard.traffic

import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class TransitIdentity(val provider: String, val value: String) {
    init { require(provider.isNotBlank() && value.isNotBlank()) }
}

@Serializable
data class TrafficPoint(val latitude: Double, val longitude: Double) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude.isFinite() && longitude in -180.0..180.0)
    }
}

@Serializable
enum class JourneyMode { BUS, RAIL }

@Serializable
data class JourneyStop(
    val identity: TransitIdentity,
    val name: String,
    val order: Int,
    val point: TrafficPoint? = null,
    val boardingAllowed: Boolean = true,
) {
    init { require(name.isNotBlank() && order > 0) }
}

@Serializable
data class JourneyLinePattern(
    val line: TransitIdentity,
    val label: String,
    val mode: JourneyMode,
    val region: String,
    val direction: String,
    val directionLabel: String,
    val sourceRevision: String,
    val stops: List<JourneyStop>,
    val circular: Boolean = false,
) {
    init {
        require(label.isNotBlank() && region.isNotBlank())
        require(direction.isNotBlank() && directionLabel.isNotBlank() && sourceRevision.isNotBlank())
        require(stops.size >= 2)
        require(stops.zipWithNext().all { (a, b) -> a.order < b.order })
    }

    fun boardingChoices(): List<JourneyStop> = stops.filter { it.boardingAllowed }

    fun selectLeg(
        fromOrder: Int,
        toOrder: Int,
        id: String = UUID.randomUUID().toString(),
    ): JourneyLeg {
        val from = stops.singleOrNull { it.order == fromOrder }
            ?: throw IllegalArgumentException("승차 지점을 확인해 주세요.")
        val to = stops.singleOrNull { it.order == toOrder }
            ?: throw IllegalArgumentException("하차 지점을 확인해 주세요.")
        require(from.boardingAllowed && to.boardingAllowed) { "미정차 지점은 승하차할 수 없습니다." }
        require(from.order != to.order) { "승차와 하차 지점이 같을 수 없습니다." }
        require(circular || from.order < to.order) { "하차 지점은 승차 지점 다음에 있어야 합니다." }
        val selected = if (!circular || from.order < to.order) {
            stops.filter { it.order in fromOrder..toOrder }
        } else {
            val offset = stops.last().order
            stops.filter { it.order >= fromOrder } +
                stops.filter { it.order <= toOrder }.map {
                    val wrappedOrder = it.order.toLong() + offset.toLong()
                    require(wrappedOrder <= Int.MAX_VALUE) { "순환선 역 순서를 확인해 주세요." }
                    it.copy(order = wrappedOrder.toInt())
                }
        }
        return JourneyLeg(id, line, label, mode, region, direction, directionLabel, sourceRevision, selected)
    }

    fun stopChoiceLabel(stop: JourneyStop): String {
        val sameName = boardingChoices().filter { it.name.trim() == stop.name.trim() }
        if (sameName.map { it.identity }.distinct().size > 1) {
            val next = stops.firstOrNull { it.order > stop.order && it.boardingAllowed }
            val previous = stops.lastOrNull { it.order < stop.order && it.boardingAllowed }
            val neighbor = next?.let { " · 다음 " + it.name }
                ?: previous?.let { " · 이전 " + it.name }.orEmpty()
            return stop.name + " · 순서 " + stop.order + neighbor
        }
        val occurrences = stops.filter { it.identity == stop.identity && it.boardingAllowed }
        if (occurrences.size < 2) return stop.name
        return stop.name + " · " + (occurrences.indexOfFirst { it.order == stop.order } + 1) + "번째 방문"
    }
}

@Serializable
data class JourneyLeg(
    val id: String,
    val line: TransitIdentity,
    val label: String,
    val mode: JourneyMode,
    val region: String,
    val direction: String,
    val directionLabel: String,
    val sourceRevision: String,
    val stops: List<JourneyStop>,
) {
    init {
        require(id.isNotBlank() && label.isNotBlank() && region.isNotBlank())
        require(direction.isNotBlank() && directionLabel.isNotBlank() && sourceRevision.isNotBlank())
        require(stops.size >= 2)
        require(stops.zipWithNext().all { (a, b) -> a.order < b.order })
        require(stops.first().boardingAllowed && stops.last().boardingAllowed)
    }
    val boarding: JourneyStop get() = stops.first()
    val alighting: JourneyStop get() = stops.last()
}

@Serializable
data class JourneyDraft(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val legs: List<JourneyLeg>,
) {
    fun validate() {
        require(id.isNotBlank())
        require(name.isNotBlank()) { "경로 이름을 입력해 주세요." }
        require(legs.isNotEmpty()) { "교통수단을 하나 이상 추가해 주세요." }
        require(legs.map { it.id }.distinct().size == legs.size) { "중복된 구간을 확인해 주세요." }
    }
}

@Serializable
data class SavedJourney(
    val id: String,
    val name: String,
    val legs: List<JourneyLeg>,
    val revision: Long,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
) {
    init {
        JourneyDraft(id, name, legs).validate()
        require(revision > 0 && createdAtMillis >= 0 && updatedAtMillis >= createdAtMillis)
    }
    fun toDraft(): JourneyDraft = JourneyDraft(id, name, legs)
    // A changed direction, stop occurrence, or source revision must invalidate cached results.
    fun requestKey(): String = id + ":" + revision + ":" + sha256(trafficJson.encodeToString(this))
}

internal val trafficJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = false
}

internal fun sha256(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

interface JourneyCatalogue {
    suspend fun search(mode: JourneyMode, query: String): List<JourneyLinePattern>
    suspend fun pattern(line: TransitIdentity, direction: String): JourneyLinePattern?
}
