package com.hsk.transitboard.data.bus

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SavedTransitPairEntity::class],
    version = 1,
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
                ).build().also { instance = it }
            }

        private const val DATABASE_NAME = "transit-board.db"
    }
}
