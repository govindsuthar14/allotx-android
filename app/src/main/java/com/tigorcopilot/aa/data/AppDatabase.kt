package com.tigorcopilot.aa.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        RoadHazardEntity::class,
        TripEntity::class,
        TripPointEntity::class,
        HealthAlertEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun hazardDao(): HazardDao
    abstract fun tripDao(): TripDao
    abstract fun healthAlertDao(): HealthAlertDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "tigor_copilot.db"
                ).build().also { INSTANCE = it }
            }
    }
}
