package com.hsk.transitboard.data.bus

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface SavedTransitPairRepository {
    fun observePairs(): Flow<List<SavedTransitRouteStopPair>>
    suspend fun upsertPair(pair: TransitRouteStopPair): Long
    suspend fun reorderPairs(pairs: List<SavedTransitRouteStopPair>)
    suspend fun deletePair(id: Long)
}

data class SavedTransitRouteStopPair(
    val id: Long,
    val stopCity: TransitCity,
    val stop: TransitStopRef,
    val routeCity: TransitCity,
    val route: TransitRouteRef,
    val sortOrder: Int,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
) {
    val pair: TransitRouteStopPair
        get() = TransitRouteStopPair(
            stopCity = stopCity,
            stop = stop,
            routeCity = routeCity,
            route = route,
        )
}

class DefaultSavedTransitPairRepository(
    private val dao: SavedTransitPairDao,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : SavedTransitPairRepository {
    private val reorderMutex = Mutex()

    override fun observePairs(): Flow<List<SavedTransitRouteStopPair>> =
        dao.observePairs().map { entities ->
            entities.map { it.toDomain() }
        }

    override suspend fun upsertPair(pair: TransitRouteStopPair): Long {
        val keys = pair.toSavedTransitPairKeys()
        val timestamp = nowMillis()
        val nextSortOrder = (dao.maxSortOrder() ?: -1) + 1
        val insertId = dao.insertIgnoring(
            pair.toSavedTransitPairEntity(
                keys = keys,
                sortOrder = nextSortOrder,
                createdAtMillis = timestamp,
                updatedAtMillis = timestamp,
            ),
        )

        if (insertId != INSERT_CONFLICT) {
            return insertId
        }

        dao.touchByKeys(
            stopKey = keys.stopKey,
            routeKey = keys.routeKey,
            updatedAtMillis = timestamp,
        )
        return dao.findIdByKeys(
            stopKey = keys.stopKey,
            routeKey = keys.routeKey,
        ) ?: INSERT_CONFLICT
    }

    override suspend fun deletePair(id: Long) {
        dao.deleteById(id)
    }

    override suspend fun reorderPairs(pairs: List<SavedTransitRouteStopPair>) {
        if (pairs.isEmpty()) {
            return
        }

        reorderMutex.withLock {
            val currentSortOrders = dao.findSortOrdersByIds(pairs.map { it.id })
                .associate { it.id to it.sortOrder }
            val existingPairs = pairs.filter { it.id in currentSortOrders }
            val sortOrderSlots = existingPairs
                .map { currentSortOrders.getValue(it.id) }
                .sorted()
            val updates = existingPairs.zip(sortOrderSlots)
                .filter { (pair, sortOrder) -> currentSortOrders[pair.id] != sortOrder }
                .map { (pair, sortOrder) ->
                    SavedTransitPairSortOrderUpdate(
                        id = pair.id,
                        sortOrder = sortOrder,
                    )
                }

            if (updates.isEmpty()) {
                return@withLock
            }

            dao.updateSortOrders(
                updates = updates,
                updatedAtMillis = nowMillis(),
            )
        }
    }

    private companion object {
        const val INSERT_CONFLICT = -1L
    }
}

@Dao
interface SavedTransitPairDao {
    @Query("SELECT * FROM saved_transit_pairs ORDER BY sortOrder ASC, id ASC")
    fun observePairs(): Flow<List<SavedTransitPairEntity>>

    @Query("SELECT MAX(sortOrder) FROM saved_transit_pairs")
    suspend fun maxSortOrder(): Int?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoring(entity: SavedTransitPairEntity): Long

    @Query(
        """
        SELECT id
        FROM saved_transit_pairs
        WHERE stopKey = :stopKey AND routeKey = :routeKey
        LIMIT 1
        """,
    )
    suspend fun findIdByKeys(
        stopKey: String,
        routeKey: String,
    ): Long?

    @Query(
        """
        UPDATE saved_transit_pairs
        SET updatedAtMillis = :updatedAtMillis
        WHERE stopKey = :stopKey AND routeKey = :routeKey
        """,
    )
    suspend fun touchByKeys(
        stopKey: String,
        routeKey: String,
        updatedAtMillis: Long,
    )

    @Query("DELETE FROM saved_transit_pairs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT id, sortOrder FROM saved_transit_pairs WHERE id IN (:ids)")
    suspend fun findSortOrdersByIds(ids: List<Long>): List<SavedTransitPairSortOrderUpdate>

    @Transaction
    suspend fun updateSortOrders(
        updates: List<SavedTransitPairSortOrderUpdate>,
        updatedAtMillis: Long,
    ) {
        updates.forEach { update ->
            updateSortOrder(
                id = update.id,
                sortOrder = update.sortOrder,
                updatedAtMillis = updatedAtMillis,
            )
        }
    }

    @Query(
        """
        UPDATE saved_transit_pairs
        SET sortOrder = :sortOrder,
            updatedAtMillis = :updatedAtMillis
        WHERE id = :id
        """,
    )
    suspend fun updateSortOrder(
        id: Long,
        sortOrder: Int,
        updatedAtMillis: Long,
    )
}

data class SavedTransitPairSortOrderUpdate(
    val id: Long,
    val sortOrder: Int,
)

@Entity(
    tableName = "saved_transit_pairs",
    indices = [
        Index(
            value = ["stopKey", "routeKey"],
            unique = true,
        ),
    ],
)
data class SavedTransitPairEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val stopKey: String,
    val routeKey: String,
    val stopCityKey: String,
    val stopCityDisplayName: String,
    val stopCityNormalizedName: String,
    val stopCityTagoCityCode: String?,
    val stopCityGbisAreaId: String?,
    val stopCityIsSeoul: Boolean,
    val routeCityKey: String,
    val routeCityDisplayName: String,
    val routeCityNormalizedName: String,
    val routeCityTagoCityCode: String?,
    val routeCityGbisAreaId: String?,
    val routeCityIsSeoul: Boolean,
    val stopDisplayId: String,
    val stopDisplayName: String?,
    val stopTagoNodeId: String?,
    val stopSeoulArsId: String?,
    val stopSeoulStationId: String?,
    val stopGbisStationId: String?,
    val routeNumber: String,
    val routeTagoRouteId: String?,
    val routeSeoulBusRouteId: String?,
    val routeGbisRouteId: String?,
    val routeTypeProvider: String?,
    val routeTypeCode: String?,
    val routeTypeName: String?,
    val sortOrder: Int,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

internal data class SavedTransitPairKeys(
    val stopKey: String,
    val routeKey: String,
    val stopCityKey: String,
    val routeCityKey: String,
)

internal fun TransitRouteStopPair.toSavedTransitPairEntity(
    keys: SavedTransitPairKeys = toSavedTransitPairKeys(),
    sortOrder: Int,
    createdAtMillis: Long,
    updatedAtMillis: Long,
): SavedTransitPairEntity =
    SavedTransitPairEntity(
        stopKey = keys.stopKey,
        routeKey = keys.routeKey,
        stopCityKey = keys.stopCityKey,
        stopCityDisplayName = stopCity.displayName,
        stopCityNormalizedName = stopCity.normalizedName,
        stopCityTagoCityCode = stopCity.providerIds.tagoCityCode,
        stopCityGbisAreaId = stopCity.providerIds.gbisAreaId,
        stopCityIsSeoul = stopCity.providerIds.isSeoul,
        routeCityKey = keys.routeCityKey,
        routeCityDisplayName = routeCity.displayName,
        routeCityNormalizedName = routeCity.normalizedName,
        routeCityTagoCityCode = routeCity.providerIds.tagoCityCode,
        routeCityGbisAreaId = routeCity.providerIds.gbisAreaId,
        routeCityIsSeoul = routeCity.providerIds.isSeoul,
        stopDisplayId = stop.displayId,
        stopDisplayName = stop.displayName,
        stopTagoNodeId = stop.providerIds.tagoNodeId,
        stopSeoulArsId = stop.providerIds.seoulArsId,
        stopSeoulStationId = stop.providerIds.seoulStationId,
        stopGbisStationId = stop.providerIds.gbisStationId,
        routeNumber = route.routeNumber.value,
        routeTagoRouteId = route.providerIds.tagoRouteId,
        routeSeoulBusRouteId = route.providerIds.seoulBusRouteId,
        routeGbisRouteId = route.providerIds.gbisRouteId,
        routeTypeProvider = route.routeType?.provider?.name,
        routeTypeCode = route.routeType?.code,
        routeTypeName = route.routeType?.name,
        sortOrder = sortOrder,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
    )

internal fun SavedTransitPairEntity.toDomain(): SavedTransitRouteStopPair =
    SavedTransitRouteStopPair(
        id = id,
        stopCity = TransitCity(
            displayName = stopCityDisplayName,
            normalizedName = stopCityNormalizedName,
            providerIds = ProviderCityIds(
                tagoCityCode = stopCityTagoCityCode,
                gbisAreaId = stopCityGbisAreaId,
                isSeoul = stopCityIsSeoul,
            ),
        ),
        stop = TransitStopRef(
            displayId = stopDisplayId,
            displayName = stopDisplayName,
            providerIds = ProviderStopIds(
                tagoNodeId = stopTagoNodeId,
                seoulArsId = stopSeoulArsId,
                seoulStationId = stopSeoulStationId,
                gbisStationId = stopGbisStationId,
            ),
        ),
        routeCity = TransitCity(
            displayName = routeCityDisplayName,
            normalizedName = routeCityNormalizedName,
            providerIds = ProviderCityIds(
                tagoCityCode = routeCityTagoCityCode,
                gbisAreaId = routeCityGbisAreaId,
                isSeoul = routeCityIsSeoul,
            ),
        ),
        route = TransitRouteRef(
            routeNumber = RouteNumber(routeNumber),
            providerIds = ProviderRouteIds(
                tagoRouteId = routeTagoRouteId,
                seoulBusRouteId = routeSeoulBusRouteId,
                gbisRouteId = routeGbisRouteId,
            ),
            routeType = toTransitRouteType(),
        ),
        sortOrder = sortOrder,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
    )

private fun SavedTransitPairEntity.toTransitRouteType(): TransitRouteType? {
    val providerName = routeTypeProvider?.takeIf(String::isNotBlank) ?: return null
    val code = routeTypeCode?.takeIf(String::isNotBlank) ?: return null
    val provider = runCatching { BusDataProvider.valueOf(providerName) }.getOrNull()
        ?: return null
    return TransitRouteType(
        provider = provider,
        code = code,
        name = routeTypeName?.takeIf(String::isNotBlank),
    )
}

internal fun TransitRouteStopPair.toSavedTransitPairKeys(): SavedTransitPairKeys {
    val stopCityKey = stopCity.toTransitCityKey()
    val routeCityKey = routeCity.toTransitCityKey()
    return SavedTransitPairKeys(
        stopKey = stop.toStopKey(stopCityKey),
        routeKey = route.toRouteKey(routeCityKey),
        stopCityKey = stopCityKey,
        routeCityKey = routeCityKey,
    )
}

private fun TransitCity.toTransitCityKey(): String =
    when {
        providerIds.isSeoul -> "seoul"
        providerIds.gbisAreaId.hasText() -> "gbis:${providerIds.gbisAreaId}"
        providerIds.tagoCityCode.hasText() -> "tago:${providerIds.tagoCityCode}"
        else -> "display:${normalizedName.trim().lowercase()}"
    }

private fun TransitStopRef.toStopKey(stopCityKey: String): String =
    when {
        providerIds.seoulStationId.hasText() -> "seoul-station:${providerIds.seoulStationId}"
        providerIds.seoulArsId.hasText() -> "seoul-ars:${providerIds.seoulArsId}"
        providerIds.gbisStationId.hasText() -> "gbis:${providerIds.gbisStationId}"
        providerIds.tagoNodeId.hasText() -> "tago:${providerIds.tagoNodeId}"
        else -> "$stopCityKey:display-stop:${displayId.trim()}"
    }

private fun TransitRouteRef.toRouteKey(routeCityKey: String): String =
    when {
        providerIds.seoulBusRouteId.hasText() -> "seoul:${providerIds.seoulBusRouteId}"
        providerIds.gbisRouteId.hasText() -> "gbis:${providerIds.gbisRouteId}"
        providerIds.tagoRouteId.hasText() -> "tago:${providerIds.tagoRouteId}"
        else -> "$routeCityKey:route-number:${routeNumber.value.trim()}"
    }

private fun String?.hasText(): Boolean =
    !isNullOrBlank()
