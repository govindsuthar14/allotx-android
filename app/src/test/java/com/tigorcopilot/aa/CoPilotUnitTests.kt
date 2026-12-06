package com.tigorcopilot.aa

import com.tigorcopilot.aa.ai.AiMechanicEngine
import com.tigorcopilot.aa.core.LiveTelemetry
import com.tigorcopilot.aa.data.HealthSeverity
import com.tigorcopilot.aa.obd.TigorFuelCalculator
import com.tigorcopilot.aa.radar.PotholeRadarEngine
import org.junit.Assert.*
import org.junit.Test

class CoPilotUnitTests {
    @Test
    fun fuelCalculator_revotron12L_producesRealisticIdleAndCruiseFlow() {
        val idle = TigorFuelCalculator.estimateFuelLitersPerHour(rpm = 850, mapKpa = 32, intakeTempC = 35)
        val cruise = TigorFuelCalculator.estimateFuelLitersPerHour(rpm = 2400, mapKpa = 55, intakeTempC = 35)
        assertTrue("Idle fuel flow should be 0.4-1.2 L/h, got $idle", idle in 0.4..1.2)
        assertTrue("Cruise fuel flow should exceed idle, got $cruise", cruise > idle * 2.0)
    }

    @Test
    fun aiMechanic_flagsOverheatAndAlternatorDipCorrectly() {
        val ai = AiMechanicEngine()
        val normal = ai.evaluateOfflineRules(LiveTelemetry(rpm = 2000, coolantTempC = 86, batteryVolts = 13.8f))
        assertEquals(HealthSeverity.HEALTHY, normal.severity)

        val altDip = ai.evaluateOfflineRules(LiveTelemetry(rpm = 2000, coolantTempC = 86, batteryVolts = 11.9f))
        assertEquals(HealthSeverity.SERVICE_SOON, altDip.severity)

        val overheat = ai.evaluateOfflineRules(LiveTelemetry(rpm = 2200, coolantTempC = 106, batteryVolts = 13.8f))
        assertEquals(HealthSeverity.PULL_OVER_NOW, overheat.severity)
    }

    @Test
    fun potholeRadar_geohashAndDistanceAreAccurate() {
        val gh = PotholeRadarEngine.encodeGeohash(23.0225, 72.5714, 7)
        assertEquals(7, gh.length)
        val dist = PotholeRadarEngine.distanceMeters(23.0225, 72.5714, 23.0235, 72.5714)
        assertTrue("Expected ~111m, got $dist", dist in 105.0..118.0)
    }
}
