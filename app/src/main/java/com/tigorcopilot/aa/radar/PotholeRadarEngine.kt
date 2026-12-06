package com.tigorcopilot.aa.radar

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.tigorcopilot.aa.data.HazardType
import kotlin.math.*

data class DetectedHazardEvent(
    val type: HazardType,
    val peakG: Float,
    val speedKmh: Float
)

/**
 * Mount-angle independent IMU road hazard classifier.
 * Projects linear acceleration onto world-vertical Z-axis using rotation matrix,
 * cross-checked with OBD-II/GPS speed to reject braking/acceleration false positives.
 */
class PotholeRadarEngine(
    context: Context,
    private val speedProvider: () -> Float,
    private val onHazardDetected: (DetectedHazardEvent) -> Unit
) : SensorEventListener {

    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelSensor = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val rotSensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val rotationMatrix = FloatArray(9) { if (it % 4 == 0) 1f else 0f }
    private val zWindow = ArrayDeque<Float>(40)
    private var lastTriggerMs = 0L

    fun start() {
        accelSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        rotSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        sm.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                // World vertical Z component (row 2 of rotation matrix)
                val worldZ = rotationMatrix[6] * ax + rotationMatrix[7] * ay + rotationMatrix[8] * az
                val zG = worldZ / 9.80665f
                analyzeVerticalG(zG)
            }
        }
    }

    private fun analyzeVerticalG(zG: Float) {
        if (zWindow.size >= 35) zWindow.removeFirst()
        zWindow.addLast(zG)

        val speed = speedProvider()
        if (speed < 10f) return // Ignore stationary door slams or phone handling

        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < 3500L) return

        val minG = zWindow.minOrNull() ?: 0f
        val maxG = zWindow.maxOrNull() ?: 0f
        val absPeak = max(abs(minG), abs(maxG))

        // Pattern 1: Deep Pothole (sharp downward drop followed by harsh rebound)
        if (minG <= -0.85f && maxG >= 0.75f) {
            lastTriggerMs = now
            onHazardDetected(DetectedHazardEvent(HazardType.POTHOLE, absPeak, speed))
            zWindow.clear()
            return
        }

        // Pattern 2: Unmarked Speed Breaker (strong upward lift then settle)
        if (maxG >= 0.65f && minG >= -0.55f) {
            lastTriggerMs = now
            onHazardDetected(DetectedHazardEvent(HazardType.SPEED_BREAKER, maxG, speed))
            zWindow.clear()
            return
        }

        // Pattern 3: Rough / Broken Road Patch (sustained RMS vibration)
        if (zWindow.size >= 30) {
            val rms = sqrt(zWindow.map { it * it }.average()).toFloat()
            if (rms >= 0.38f) {
                lastTriggerMs = now
                onHazardDetected(DetectedHazardEvent(HazardType.ROUGH_PATCH, rms, speed))
                zWindow.clear()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    companion object {
        fun encodeGeohash(lat: Double, lon: Double, precision: Int = 7): String {
            val base32 = "0123456789bcdefghjkmnpqrstuvwxyz"
            var minLat = -90.0; var maxLat = 90.0
            var minLon = -180.0; var maxLon = 180.0
            var isEven = true; var bit = 0; var ch = 0
            val sb = StringBuilder()
            while (sb.length < precision) {
                if (isEven) {
                    val mid = (minLon + maxLon) / 2
                    if (lon >= mid) { ch = ch or (1 shl (4 - bit)); minLon = mid } else maxLon = mid
                } else {
                    val mid = (minLat + maxLat) / 2
                    if (lat >= mid) { ch = ch or (1 shl (4 - bit)); minLat = mid } else maxLat = mid
                }
                isEven = !isEven
                if (bit < 4) bit++ else { sb.append(base32[ch]); bit = 0; ch = 0 }
            }
            return sb.toString()
        }

        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2 * r * asin(sqrt(a))
        }
    }
}
