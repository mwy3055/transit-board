package com.hsk.transitboard.data.credentials

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.hsk.transitboard.data.bus.BusApproachQuery
import com.hsk.transitboard.data.bus.BusStopDataException
import com.hsk.transitboard.data.bus.SeoulBusStopDataStore
import com.hsk.transitboard.data.bus.SeoulTransitSearchRepository
import com.hsk.transitboard.data.bus.seoulBusClient
import com.hsk.transitboard.traffic.live.KtorTrafficTransport
import com.hsk.transitboard.traffic.live.TrafficCredentials
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

/** Debug builds only. The shell can populate missing keys, never read back or replace a key. */
class SeoulKeyProvider : ContentProvider() {
    private val repository by lazy { ApiKeyRepository(requireNotNull(context)) }
    private val writing = AtomicBoolean()
    @Volatile private var failed = false

    override fun onCreate() = true

    private fun checkCaller() {
        if (Binder.getCallingUid() != 2000) throw SecurityException("ADB shell only")
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        checkCaller()
        require((uri.path == "/seoul" || uri.path == "/additional") && mode == "w")
        val additional = uri.path == "/additional"
        check(writing.compareAndSet(false, true))
        val pipe = ParcelFileDescriptor.createPipe()
        thread(name = "api-key-import") {
            val buffer = ByteArray(if (additional) 8193 else 1025)
            try {
                ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).use { input ->
                    var size = 0
                    while (size < buffer.size) {
                        val count = input.read(buffer, size, buffer.size - size)
                        if (count < 0) break
                        size += count
                    }
                    require(size in 1 until buffer.size)
                    val payload = buffer.decodeToString(endIndex = size, throwOnInvalidSequence = true)
                    runBlocking {
                        val expected = if (additional) {
                            val extra = Json.decodeFromString<TrafficCredentials>(payload)
                            val merged = repository.load().withAdditionalKeys(extra)
                            repository.initializeAdditional(extra)
                            merged
                        } else {
                            require(payload.all { it.code in 33..126 })
                            TrafficCredentials(seoulBus = payload).also { repository.initialize(it) }
                        }
                        check(repository.load() == expected)
                    }
                }
                failed = false
            } catch (_: Exception) {
                failed = true
            } finally {
                buffer.fill(0)
                writing.set(false)
            }
        }
        return pipe[1]
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        checkCaller()
        val probe = ProviderCheck.entries.singleOrNull { it.method == method }
        require(method == "status" || method == "keyStatus" || method == "verify470" || probe != null)
        val result = Bundle()
        val status = try {
            when {
                writing.get() -> "writing"
                failed && method != "keyStatus" -> "import_failed"
                else -> runBlocking {
                    val credentials = repository.load()
                    when {
                        probe != null -> KtorTrafficTransport().use { client ->
                            probe.run(credentials, client, requireNotNull(context).filesDir)
                        }
                        method == "keyStatus" -> {
                            result.putBoolean("seoulBus", credentials.seoulBus.isNotBlank())
                            result.putBoolean("publicData", credentials.publicData.isNotBlank())
                            result.putBoolean("seoulOpenData", credentials.seoulOpenData.isNotBlank())
                            result.putBoolean("seoulSubway", credentials.seoulSubway.isNotBlank())
                            result.putBoolean("its", credentials.its.isNotBlank())
                            if (failed) "import_failed" else "readable"
                        }
                        credentials.seoulBus.isBlank() -> "missing"
                        method == "status" -> "configured"
                        else -> verifyPublicRoute(credentials.seoulBus)
                    }
                }
            }
        } catch (_: ApiKeyStorageException) {
            "storage_error"
        } catch (failure: BusStopDataException) {
            when (failure.reason) {
                is BusStopDataException.Reason.ApiRejected -> "api_rejected"
                is BusStopDataException.Reason.Network -> "network_error"
                else -> "route_data_error"
            }
        } catch (_: Exception) {
            "verification_failed"
        }
        return result.apply { putString("status", status) }
    }

    // Never query saved routes, device location, or a caller-supplied URL.
    private suspend fun verifyPublicRoute(key: String): String {
        val client = seoulBusClient()
        try {
            val search = SeoulTransitSearchRepository(key, client)
            val route = search.search("470").routes.firstOrNull {
                it.route.providerIds.seoulBusRouteId == "100100073"
            } ?: return "route_not_found"
            val stop = search.getStopsForRoute(route).firstOrNull {
                it.stop.providerIds.seoulArsId?.matches(Regex("[0-9]{5}")) == true
            } ?: return "stop_not_found"
            val result = SeoulBusStopDataStore(key, client).getApproachingBuses(
                BusApproachQuery(route.city, route.route.routeNumber, stop.stop, route.route.providerIds),
            )
            return if (result.vehicles.isEmpty()) "arrival_response_no_vehicles" else "live_arrivals"
        } finally {
            client.close()
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
}
