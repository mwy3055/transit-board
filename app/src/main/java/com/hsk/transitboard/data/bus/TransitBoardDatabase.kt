package com.hsk.transitboard.data.bus

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SavedTransitPairEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class TransitBoardDatabase : RoomDatabase() {
    abstract fun savedTransitPairDao(): SavedTransitPairDao

    companion object {
        @Volatile
        private var instance: TransitBoardDatabase? = null

        fun getInstance(context: Context): TransitBoardDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TransitBoardDatabase::class.java,
                    DATABASE_NAME,
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }

        private const val DATABASE_NAME = "transit-board.db"

        internal val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE saved_transit_pairs ADD COLUMN routeTypeProvider TEXT")
                db.execSQL("ALTER TABLE saved_transit_pairs ADD COLUMN routeTypeCode TEXT")
                db.execSQL("ALTER TABLE saved_transit_pairs ADD COLUMN routeTypeName TEXT")
            }
        }

        internal val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE saved_transit_pairs ADD COLUMN stopLatitude REAL")
                db.execSQL("ALTER TABLE saved_transit_pairs ADD COLUMN stopLongitude REAL")
            }
        }
    }
}
