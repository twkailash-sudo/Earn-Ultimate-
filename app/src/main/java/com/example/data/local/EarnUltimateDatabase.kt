package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        UserStatsEntity::class,
        AdRequestEntity::class,
        RewardTransactionEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class EarnUltimateDatabase : RoomDatabase() {
    abstract fun statsDao(): StatsDao

    companion object {
        private const val DB_NAME = "earn_ultimate_database.db"

        @Volatile
        private var INSTANCE: EarnUltimateDatabase? = null

        fun getInstance(context: Context): EarnUltimateDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    EarnUltimateDatabase::class.java,
                    DB_NAME
                ).build().also { INSTANCE = it }
            }
        }
    }
}
