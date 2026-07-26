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
    suspend fun updateStopLocation(
        stopCity: TransitCity,
        stop: TransitStopRef,
        stopLocation: GeoCoordinate,
    )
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
    val stopLocation: GeoCoordinate? = null,
) {
    val pair: TransitRouteStopPair
        get() = TransitRouteStopPair(
            stopCity = stopCity,
            stop = stop,
            routeCity = routeCity,
            route = route,
            stopLocation = stopLocation,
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
        return dao.upsertAndPropagateStopLocation(
            pair.toSavedTransitPairEntity(
                keys = keys,
                sortOrder = 0,
                createdAtMillis = timestamp,
                updatedAtMillis = timestamp,
            ),
            stopKeys = pair.stop.toStopKeys(keys.stopCityKey),
            routeKey = keys.routeKey,
            updatedAtMillis = timestamp,
        )
    }

    override suspend fun updateStopLocation(
        stopCity: TransitCity,
        stop: TransitStopRef,
        stopLocation: GeoCoordinate,
    ) {
        val stopKeys = stop.toStopKeys(stopCity.toTransitCityKey())
        dao.updateStopLocationByStopAliases(
            stopKeys = stopKeys,
            seoulArsId = stop.providerIds.seoulArsId?.takeIf(String::isNotBlank),
            seoulStationId = stop.providerIds.seoulStationId?.takeIf(String::isNotBlank),
            stopLatitude = stopLocation.latitude,
            stopLongitude = stopLocation.longitude,
            updatedAtMillis = nowMillis(),
        )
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
        WHERE routeKey = :routeKey
          AND (
            stopKey IN (:stopKeys)
            OR (:seoulArsId IS NOT NULL AND stopSeoulArsId = :seoulArsId)
            OR (:seoulStationId IS NOT NULL AND stopSeoulStationId = :seoulStationId)
          )
        ORDER BY id ASC
        LIMIT 1
        """,
    )
    suspend fun findIdByStopAliases(
        stopKeys: List<String>,
        routeKey: String,
        seoulArsId: String?,
        seoulStationId: String?,
    ): Long?

    @Query(
        """
        UPDATE saved_transit_pairs
        SET updatedAtMillis = :updatedAtMillis
        WHERE routeKey = :routeKey
          AND (
            stopKey IN (:stopKeys)
            OR (:seoulArsId IS NOT NULL AND stopSeoulArsId = :seoulArsId)
            OR (:seoulStationId IS NOT NULL AND stopSeoulStationId = :seoulStationId)
          )
        """,
    )
    suspend fun touchByStopAliases(
        stopKeys: List<String>,
        routeKey: String,
        seoulArsId: String?,
        seoulStationId: String?,
        updatedAtMillis: Long,
    )

    @Query(
        """
        UPDATE saved_transit_pairs
        SET stopLatitude = :stopLatitude,
            stopLongitude = :stopLongitude,
            updatedAtMillis = :updatedAtMillis
        WHERE stopKey IN (:stopKeys)
           OR (:seoulArsId IS NOT NULL AND stopSeoulArsId = :seoulArsId)
           OR (:seoulStationId IS NOT NULL AND stopSeoulStationId = :seoulStationId)
        """,
    )
    suspend fun updateStopLocationByStopAliases(
        stopKeys: List<String>,
        seoulArsId: String?,
        seoulStationId: String?,
        stopLatitude: Double,
        stopLongitude: Double,
        updatedAtMillis: Long,
    )

    @Transaction
    suspend fun upsertAndPropagateStopLocation(
        entity: SavedTransitPairEntity,
        stopKeys: List<String>,
        routeKey: String,
        updatedAtMillis: Long,
    ): Long {
        require(stopKeys.isNotEmpty()) { "stopKeys cannot be empty" }
        val stopLatitude = entity.stopLatitude
        val stopLongitude = entity.stopLongitude
        val seoulArsId = entity.stopSeoulArsId?.takeIf(String::isNotBlank)
        val seoulStationId = entity.stopSeoulStationId?.takeIf(String::isNotBlank)
        val existingId = findIdByStopAliases(
            stopKeys = stopKeys,
            routeKey = routeKey,
            seoulArsId = seoulArsId,
            seoulStationId = seoulStationId,
        )
        if (existingId != null) {
            if (stopLatitude != null && stopLongitude != null) {
                updateStopLocationByStopAliases(
                    stopKeys = stopKeys,
                    seoulArsId = seoulArsId,
                    seoulStationId = seoulStationId,
                    stopLatitude = stopLatitude,
                    stopLongitude = stopLongitude,
                    updatedAtMillis = updatedAtMillis,
                )
            }
            touchByStopAliases(
                stopKeys = stopKeys,
                routeKey = routeKey,
                seoulArsId = seoulArsId,
                seoulStationId = seoulStationId,
                updatedAtMillis = updatedAtMillis,
            )
            return existingId
        }

        val entityWithSortOrder = entity.copy(
            sortOrder = (maxSortOrder() ?: -1) + 1,
        )
        val insertId = insertIgnoring(entityWithSortOrder)
        if (stopLatitude != null && stopLongitude != null) {
            updateStopLocationByStopAliases(
                stopKeys = stopKeys,
                seoulArsId = seoulArsId,
                seoulStationId = seoulStationId,
                stopLatitude = stopLatitude,
                stopLongitude = stopLongitude,
                updatedAtMillis = updatedAtMillis,
            )
        }
        if (insertId != INSERT_CONFLICT) {
            return insertId
        }

        touchByStopAliases(
            stopKeys = stopKeys,
            routeKey = routeKey,
            seoulArsId = seoulArsId,
            seoulStationId = seoulStationId,
            updatedAtMillis = updatedAtMillis,
        )
        return findIdByStopAliases(
            stopKeys = stopKeys,
            routeKey = routeKey,
            seoulArsId = seoulArsId,
            seoulStationId = seoulStationId,
        ) ?: INSERT_CONFLICT
    }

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
    val stopLatitude: Double? = null,
    val stopLongitude: Double? = null,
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
        stopLatitude = stopLocation?.latitude,
        stopLongitude = stopLocation?.longitude,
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
        stopLocation = geoCoordinateOrNull(
            latitude = stopLatitude,
            longitude = stopLongitude,
        ),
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

internal fun TransitCity.toTransitCityKey(): String =
    when {
        providerIds.isSeoul -> "seoul"
        providerIds.gbisAreaId.hasText() -> "gbis:${providerIds.gbisAreaId}"
        providerIds.tagoCityCode.hasText() -> "tago:${providerIds.tagoCityCode}"
        else -> "display:${normalizedName.trim().lowercase()}"
    }

internal fun TransitStopRef.toStopKey(stopCityKey: String): String =
    toStopKeys(stopCityKey).first()

internal fun TransitStopRef.toStopKeys(stopCityKey: String): List<String> =
    when {
        providerIds.seoulStationId.hasText() || providerIds.seoulArsId.hasText() ->
            listOfNotNull(
                providerIds.seoulStationId
                    ?.takeIf(String::isNotBlank)
                    ?.let { "seoul-station:$it" },
                providerIds.seoulArsId
                    ?.takeIf(String::isNotBlank)
                    ?.let { "seoul-ars:$it" },
            )

        providerIds.gbisStationId.hasText() -> listOf("gbis:${providerIds.gbisStationId}")
        providerIds.tagoNodeId.hasText() -> listOf("tago:${providerIds.tagoNodeId}")
        else -> listOf("$stopCityKey:display-stop:${displayId.trim()}")
    }

internal fun TransitStopRef.toStopIdentityKey(stopCityKey: String): String =
    when {
        providerIds.seoulArsId.hasText() -> "seoul-ars:${providerIds.seoulArsId}"
        else -> toStopKey(stopCityKey)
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

private const val INSERT_CONFLICT = -1L
