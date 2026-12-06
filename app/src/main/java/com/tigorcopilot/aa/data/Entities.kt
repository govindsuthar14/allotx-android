package com.tigorcopilot.aa.data

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class HazardType { POTHOLE, SPEED_BREAKER, ROUGH_PATCH }
enum class HealthSeverity { HEALTHY, SERVICE_SOON, PULL_OVER_NOW }

@Entity(tableName = "road_hazards")
data class RoadHazardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val geohash: String,
    val latitude: Double,
    val longitude: Double,
    val type: String,          // POTHOLE, SPEED_BREAKER, ROUGH_PATCH
    val peakG: Float,
    val speedKmh: Float,
    val hitCount: Int = 1,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val synced: Boolean = false
)

@Entity(tableName = "trips")
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dateKey: String,        // YYYY-MM-DD for daily grouping
    val startTimeMs: Long,
    val endTimeMs: Long = 0L,
    val isActive: Boolean = true,
    val distanceKm: Double = 0.0,
    val fuelConsumedLiters: Double = 0.0,
    val mileageKmPerLiter: Double = 0.0,
    val drivingTimeSec: Long = 0L,
    val idleTimeSec: Long = 0L,
    val maxSpeedKmh: Float = 0f,
    val avgSpeedKmh: Float = 0f,
    val harshImpacts: Int = 0,
    val startLat: Double = 0.0,
    val startLng: Double = 0.0,
    val endLat: Double = 0.0,
    val endLng: Double = 0.0
)

@Entity(tableName = "trip_points")
data class TripPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tripId: Long,
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val speedKmh: Float,
    val rpm: Int,
    val instantFuelLph: Double
)

@Entity(tableName = "health_alerts")
data class HealthAlertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long = System.currentTimeMillis(),
    val severity: String,      // HEALTHY, SERVICE_SOON, PULL_OVER_NOW
    val code: String,          // e.g. P0171, BATT_DIP, BELT_SQUEAL
    val title: String,
    val plainAdvice: String
)
