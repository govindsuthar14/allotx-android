package com.tigorcopilot.aa.trip

import com.tigorcopilot.aa.data.TripDao
import com.tigorcopilot.aa.data.TripEntity
import com.tigorcopilot.aa.data.TripPointEntity
import com.tigorcopilot.aa.radar.PotholeRadarEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Automatically starts a trip on ignition/car connect and finalizes it
 * when ignition turns off (RPM = 0 for >45s or AA disconnect).
 * Computes exact trip distance, fuel in litres, mileage (km/L), and time spent.
 */
class TripTrackingManager(private val tripDao: TripDao) {
    private var activeTrip: TripEntity? = null
    private var lastLat = 0.0
    private var lastLng = 0.0
    private var lastTickMs = 0L
    private var engineOffSinceMs = 0L
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    suspend fun onTelemetryTick(
        lat: Double,
        lng: Double,
        speedKmh: Float,
        rpm: Int,
        instantFuelLph: Double,
        engineRunning: Boolean
    ): TripEntity? {
        val now = System.currentTimeMillis()

        if (!engineRunning) {
            if (activeTrip != null) {
                if (engineOffSinceMs == 0L) engineOffSinceMs = now
                if (now - engineOffSinceMs >= 45_000L) {
                    finishActiveTrip(lat, lng)
                }
            }
            return activeTrip
        }

        engineOffSinceMs = 0L
        var trip = activeTrip ?: tripDao.getActiveTrip()
        if (trip == null) {
            val fresh = TripEntity(
                dateKey = dateFmt.format(Date(now)),
                startTimeMs = now,
                isActive = true,
                startLat = lat,
                startLng = lng,
                endLat = lat,
                endLng = lng
            )
            val id = tripDao.insertTrip(fresh)
            trip = fresh.copy(id = id)
            activeTrip = trip
            lastLat = lat
            lastLng = lng
            lastTickMs = now
            return trip
        }

        val dtSec = ((now - lastTickMs) / 1000.0).coerceIn(0.0, 10.0)
        if (dtSec < 0.8) return trip
        lastTickMs = now

        val deltaDistKm = if (lastLat != 0.0 && lat != 0.0) {
            val gpsMeters = PotholeRadarEngine.distanceMeters(lastLat, lastLng, lat, lng)
            // Fallback to OBD speed integration when indoors/tunnel
            if (gpsMeters in 0.5..300.0) gpsMeters / 1000.0 else (speedKmh * dtSec) / 3600.0
        } else {
            (speedKmh * dtSec) / 3600.0
        }

        lastLat = lat
        lastLng = lng

        val deltaFuelLiters = (instantFuelLph * dtSec) / 3600.0
        val newDist = trip.distanceKm + deltaDistKm
        val newFuel = trip.fuelConsumedLiters + deltaFuelLiters
        val newMileage = if (newFuel > 0.01) (newDist / newFuel).coerceIn(0.0, 45.0) else 0.0
        val isMoving = speedKmh >= 3f
        val newDrivingSec = trip.drivingTimeSec + if (isMoving) dtSec.toLong() else 0L
        val newIdleSec = trip.idleTimeSec + if (!isMoving) dtSec.toLong() else 0L
        val totalHrs = (newDrivingSec + newIdleSec) / 3600.0
        val avgSpd = if (totalHrs > 0.001) (newDist / totalHrs).toFloat() else 0f

        val updated = trip.copy(
            distanceKm = newDist,
            fuelConsumedLiters = newFuel,
            mileageKmPerLiter = newMileage,
            drivingTimeSec = newDrivingSec,
            idleTimeSec = newIdleSec,
            maxSpeedKmh = maxOf(trip.maxSpeedKmh, speedKmh),
            avgSpeedKmh = avgSpd,
            endLat = lat,
            endLng = lng
        )
        activeTrip = updated
        tripDao.updateTrip(updated)
        tripDao.insertPoint(
            TripPointEntity(
                tripId = updated.id,
                timestampMs = now,
                latitude = lat,
                longitude = lng,
                speedKmh = speedKmh,
                rpm = rpm,
                instantFuelLph = instantFuelLph
            )
        )
        return updated
    }

    suspend fun incrementHarshImpact() {
        val t = activeTrip ?: return
        val updated = t.copy(harshImpacts = t.harshImpacts + 1)
        activeTrip = updated
        tripDao.updateTrip(updated)
    }

    suspend fun finishActiveTrip(lat: Double = lastLat, lng: Double = lastLng) {
        val t = activeTrip ?: return
        val finalized = t.copy(
            isActive = false,
            endTimeMs = System.currentTimeMillis(),
            endLat = lat,
            endLng = lng
        )
        tripDao.updateTrip(finalized)
        activeTrip = null
        engineOffSinceMs = 0L
    }
}
