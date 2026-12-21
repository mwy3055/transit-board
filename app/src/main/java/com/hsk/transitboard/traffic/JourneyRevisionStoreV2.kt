package com.hsk.transitboard.traffic

import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

data class JourneyReadProblem(val fileName: String, val reason: String)
data class JourneyStoreSnapshot(val journeys: List<SavedJourney>, val problems: List<JourneyReadProblem> = emptyList())

class JourneyRevisionConflict : IllegalStateException("경로가 변경되었습니다. 다시 열어서 수정해 주세요.")
class JourneyStorageNeedsAttention : IllegalStateException("저장한 경로를 모두 읽지 못했습니다. 기존 자료는 보존되어 있습니다.")

interface JourneyStore {
    suspend fun load(): JourneyStoreSnapshot
    suspend fun save(draft: JourneyDraft, expectedRevision: Long? = null): SavedJourney
}

@Serializable
private data class JourneyRevisionRecord(
    val schemaVersion: Int = 1,
    val payload: String,
    val checksum: String,
)

/**
 * Each edit creates an immutable revision. Existing app databases and existing revision files
 * are never opened for writing. Unreadable revisions are retained and surfaced, not deleted.
 * The caller supplies a new, dedicated directory under its own application's filesDir.
 */
class FileJourneyRevisionStore(
    private val directory: File,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : JourneyStore {
    private val mutex = locks.getOrPut(directory.canonicalPath) { Mutex() }

    override suspend fun load(): JourneyStoreSnapshot = withContext(Dispatchers.IO) {
        mutex.withLock { readSnapshot() }
    }

    override suspend fun save(draft: JourneyDraft, expectedRevision: Long?): SavedJourney =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                draft.validate()
                val snapshot = readSnapshot()
                if (snapshot.problems.isNotEmpty()) throw JourneyStorageNeedsAttention()
                val previous = snapshot.journeys.singleOrNull { it.id == draft.id }
                if (previous?.revision != expectedRevision) throw JourneyRevisionConflict()
                val timestamp = nowMillis().coerceAtLeast(previous?.updatedAtMillis ?: 0L)
                val saved = SavedJourney(
                    id = draft.id, name = draft.name.trim(), legs = draft.legs,
                    revision = (previous?.revision ?: 0L) + 1L,
                    createdAtMillis = previous?.createdAtMillis ?: timestamp,
                    updatedAtMillis = timestamp,
                )
                val payload = trafficJson.encodeToString(saved)
                val record = trafficJson.encodeToString(
                    JourneyRevisionRecord(payload = payload, checksum = sha256(payload)),
                )
                if (!directory.isDirectory && !directory.mkdirs()) {
                    throw IllegalStateException("경로를 저장할 공간을 준비하지 못했습니다.")
                }
                val target = File(directory, "journey-" + UUID.randomUUID() + ".json")
                val bytes = record.toByteArray(Charsets.UTF_8)
                check(target.createNewFile()) { "새 경로 기록을 만들지 못했습니다." }
                // Only the empty file exclusively created above is ever opened for writing.
                FileOutputStream(target).use { output ->
                    output.write(bytes)
                    output.fd.sync()
                }
                saved
            }
        }

    private fun readSnapshot(): JourneyStoreSnapshot {
        if (!directory.exists()) return JourneyStoreSnapshot(emptyList())
        if (!directory.isDirectory) return JourneyStoreSnapshot(
            emptyList(), listOf(JourneyReadProblem(directory.name, "저장 위치를 읽을 수 없습니다.")),
        )
        val files = directory.listFiles()
            ?: return JourneyStoreSnapshot(emptyList(),
                listOf(JourneyReadProblem(directory.name, "저장 목록을 읽을 수 없습니다.")))
        val records = mutableListOf<SavedJourney>()
        val problems = mutableListOf<JourneyReadProblem>()
        files.filter { it.name.startsWith("journey-") && it.extension == "json" }.forEach { file ->
            try {
                val record = trafficJson.decodeFromString<JourneyRevisionRecord>(file.readText(Charsets.UTF_8))
                require(record.schemaVersion == 1)
                require(sha256(record.payload) == record.checksum)
                records += trafficJson.decodeFromString<SavedJourney>(record.payload)
            } catch (failure: Exception) {
                problems += JourneyReadProblem(file.name, "이 경로 기록을 읽지 못했습니다.")
            }
        }
        val latest = records.groupBy { it.id }.map { (_, revisions) ->
            val highest = revisions.maxOf { it.revision }
            val heads = revisions.filter { it.revision == highest }
            if (heads.distinct().size != 1) {
                problems += JourneyReadProblem("revision", "같은 경로의 수정 기록이 충돌합니다.")
            }
            heads.first()
        }.sortedWith(compareBy<SavedJourney> { it.createdAtMillis }.thenBy { it.id })
        return JourneyStoreSnapshot(latest, problems)
    }

    private companion object {
        val locks = ConcurrentHashMap<String, Mutex>()
    }
}
