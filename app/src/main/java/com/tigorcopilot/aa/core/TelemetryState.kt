package com.tigorcopilot.aa.core

import com.tigorcopilot.aa.data.HealthSeverity
import com.tigorcopilot.aa.data.RoadHazardEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveTelemetry(
    val connected: Boolean = false,
    val simulated: Boolean = true,
    val isParked: Boolean = true,
    val rpm: Int = 0,
    val speedKmh: Float = 0f,
    val throttlePct: Float = 0f,
    val coolantTempC: Int = 82,
    val batteryVolts: Float = 13.9f,
    val crankingMinVolts: Float = 11.4f,
    val stftPct: Float = 1.2f,
    val ltftPct: Float = 2.1f,
    val mapKpa: Int = 34,
    val intakeTempC: Int = 36,
    val instantFuelLph: Double = 0.75,
    val activeDtcs: List<String> = emptyList(),
    val healthSeverity: HealthSeverity = HealthSeverity.HEALTHY,
    val healthHeadline: String = "All Systems Nominal",
    val aiTriageSummary: String = "Tigor 1.2L Revotron running clean. Battery & fuel trims healthy.",
    val acousticStatus: String = "Idle Acoustic: Clean",
    val upcomingHazardText: String = "Road clear ahead",
    val upcomingHazardDistM: Int = -1,
    val activeTripDistanceKm: Double = 0.0,
    val activeTripFuelLiters: Double = 0.0,
    val activeTripMileageKmL: Double = 0.0,
    val activeTripDurationSec: Long = 0L,
    val latitude: Double = 23.0225,
    val longitude: Double = 72.5714,
    val bearingDeg: Float = 0f,
    val recentHazards: List<RoadHazardEntity> = emptyList()
)

object TelemetryBus {
    private val _state = MutableStateFlow(LiveTelemetry())
    val state: StateFlow<LiveTelemetry> = _state.asStateFlow()

    fun update(transform: (LiveTelemetry) -> LiveTelemetry) {
        _state.value = transform(_state.value)
    }
}
