package com.hsk.transitboard.data.bus

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TransitBoardDatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        TransitBoardDatabase::class.java,
    )

    @Test
    fun migratesVersion1To3WithoutChangingSavedOrder() {
        createLegacyDatabase(name = DATABASE_FROM_VERSION_1, version = 1)

        val migrated = helper.runMigrationsAndValidate(
            DATABASE_FROM_VERSION_1,
            3,
            true,
            TransitBoardDatabase.MIGRATION_1_2,
            TransitBoardDatabase.MIGRATION_2_3,
        )

        assertLegacyRowAndNullableCoordinates(migrated)
    }

    @Test
    fun migratesVersion2To3WithoutChangingSavedOrder() {
        createLegacyDatabase(name = DATABASE_FROM_VERSION_2, version = 2)

        val migrated = helper.runMigrationsAndValidate(
            DATABASE_FROM_VERSION_2,
            3,
            true,
            TransitBoardDatabase.MIGRATION_2_3,
        )

        assertLegacyRowAndNullableCoordinates(migrated)
    }

    private fun createLegacyDatabase(name: String, version: Int) {
        helper.createDatabase(name, version).apply {
            execSQL(
                """
                INSERT INTO saved_transit_pairs (
                    stopKey,
                    routeKey,
                    stopCityKey,
                    stopCityDisplayName,
                    stopCityNormalizedName,
                    stopCityIsSeoul,
                    routeCityKey,
                    routeCityDisplayName,
                    routeCityNormalizedName,
                    routeCityIsSeoul,
                    stopDisplayId,
                    routeNumber,
                    sortOrder,
                    createdAtMillis,
                    updatedAtMillis
                ) VALUES (
                    'seoul-ars:09168',
                    'seoul:100100009',
                    'seoul',
                    '서울특별시',
                    'seoul',
                    1,
                    'seoul',
                    '서울특별시',
                    'seoul',
                    1,
                    '09168',
                    '104',
                    7,
                    1000,
                    1000
                )
                """.trimIndent(),
            )
            close()
        }
    }

    private fun assertLegacyRowAndNullableCoordinates(database: SupportSQLiteDatabase) {
        database.query(
            """
            SELECT stopKey, routeKey, sortOrder, stopLatitude, stopLongitude
            FROM saved_transit_pairs
            """.trimIndent(),
        ).use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals("seoul-ars:09168", cursor.getString(0))
            assertEquals("seoul:100100009", cursor.getString(1))
            assertEquals(7, cursor.getInt(2))
            assertNull(cursor.getString(3))
            assertNull(cursor.getString(4))
            assertEquals(false, cursor.moveToNext())
        }
    }

    private companion object {
        const val DATABASE_FROM_VERSION_1 = "migration-from-1"
        const val DATABASE_FROM_VERSION_2 = "migration-from-2"
    }
}
