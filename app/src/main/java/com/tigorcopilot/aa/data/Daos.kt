package com.tigorcopilot.aa.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface HazardDao {
    @Query("SELECT * FROM road_hazards ORDER BY lastSeenMs DESC")
    fun observeAll(): Flow<List<RoadHazardEntity>>

    @Query("SELECT * FROM road_hazards WHERE geohash = :geohash LIMIT 1")
    suspend fun findByGeohash(geohash: String): RoadHazardEntity?

    @Query("SELECT * FROM road_hazards WHERE synced = 0")
    suspend fun getUnsynced(): List<RoadHazardEntity>

    @Query("SELECT * FROM road_hazards")
    suspend fun getAllSnapshot(): List<RoadHazardEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(hazard: RoadHazardEntity): Long

    @Query("UPDATE road_hazards SET synced = 1 WHERE id = :id")
    suspend fun markSynced(id: Long)
}

@Dao
interface TripDao {
    @Query("SELECT * FROM trips ORDER BY startTimeMs DESC")
    fun observeAllTrips(): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips WHERE dateKey = :dateKey ORDER BY startTimeMs ASC")
    suspend fun getTripsForDate(dateKey: String): List<TripEntity>

    @Query("SELECT * FROM trips WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveTrip(): TripEntity?

    @Insert
    suspend fun insertTrip(trip: TripEntity): Long

    @Update
    suspend fun updateTrip(trip: TripEntity)

    @Insert
    suspend fun insertPoint(point: TripPointEntity)

    @Query("SELECT * FROM trip_points WHERE tripId = :tripId ORDER BY timestampMs ASC")
    suspend fun getPointsForTrip(tripId: Long): List<TripPointEntity>
}

@Dao
interface HealthAlertDao {
    @Query("SELECT * FROM health_alerts ORDER BY timestampMs DESC LIMIT 50")
    fun observeAlerts(): Flow<List<HealthAlertEntity>>

    @Insert
    suspend fun insert(alert: HealthAlertEntity)
}
