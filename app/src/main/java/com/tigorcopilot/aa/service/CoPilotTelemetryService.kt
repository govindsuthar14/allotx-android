package com.tigorcopilot.aa.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Looper
import android.Manifest
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import com.tigorcopilot.aa.R
import com.tigorcopilot.aa.TigorCoPilotApp
import com.tigorcopilot.aa.ai.AiMechanicEngine
import com.tigorcopilot.aa.ai.VoiceAlertManager
import com.tigorcopilot.aa.audio.AcousticAnomalyMonitor
import com.tigorcopilot.aa.core.TelemetryBus
import com.tigorcopilot.aa.data.HealthAlertEntity
import com.tigorcopilot.aa.data.HealthSeverity
import com.tigorcopilot.aa.data.RoadHazardEntity
import com.tigorcopilot.aa.obd.ObdElm327Client
import com.tigorcopilot.aa.obd.TigorFuelCalculator
import com.tigorcopilot.aa.radar.PotholeRadarEngine
import com.tigorcopilot.aa.radar.SmoothestRouteEngine
import com.tigorcopilot.aa.trip.TripTrackingManager
import kotlinx.coroutines.*
import kotlin.math.sin

class CoPilotTelemetryService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var obdClient: ObdElm327Client
    private lateinit var aiEngine: AiMechanicEngine
    private lateinit var voiceAlerts: VoiceAlertManager
    private lateinit var potholeRadar: PotholeRadarEngine
    private lateinit var acousticMonitor: AcousticAnomalyMonitor
    private lateinit var tripManager: TripTrackingManager
    private lateinit var routeEngine: SmoothestRouteEngine
    private lateinit var fusedLocation: FusedLocationProviderClient

    private var currentLat = 23.0225
    private var currentLng = 72.5714
    private var currentBearing = 0f
    private var lastAcousticScanMs = 0L
    private var simTick = 0

    override fun onCreate() {
        super.onCreate()
        val app = TigorCoPilotApp.instance
        obdClient = ObdElm327Client(this)
        aiEngine = AiMechanicEngine()
        voiceAlerts = VoiceAlertManager(this)
        acousticMonitor = AcousticAnomalyMonitor()
        tripManager = TripTrackingManager(app.database.tripDao())
        routeEngine = SmoothestRouteEngine(app.database.hazardDao())
        fusedLocation = LocationServices.getFusedLocationProviderClient(this)

        potholeRadar = PotholeRadarEngine(
            context = this,
            speedProvider = { TelemetryBus.state.value.speedKmh },
            onHazardDetected = { event ->
                scope.launch {
                    val gh = PotholeRadarEngine.encodeGeohash(currentLat, currentLng)
                    val dao = app.database.hazardDao()
                    val existing = dao.findByGeohash(gh)
                    val entity = if (existing != null) {
                        existing.copy(
                            hitCount = existing.hitCount + 1,
                            peakG = maxOf(existing.peakG, event.peakG),
                            lastSeenMs = System.currentTimeMillis(),
                            synced = false
                        )
                    } else {
                        RoadHazardEntity(
                            geohash = gh,
                            latitude = currentLat,
                            longitude = currentLng,
                            type = event.type.name,
                            peakG = event.peakG,
                            speedKmh = event.speedKmh
                        )
                    }
                    dao.upsert(entity)
                    tripManager.incrementHarshImpact()
                    if (event.peakG >= 1.35f && app.prefs.voiceAlertsEnabled) {
                        voiceAlerts.speak("Harsh impact logged at ${event.speedKmh.toInt()} kilometers per hour.")
                    }
                }
            }
        )

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            types
        } else 0
        try {
            ServiceCompat.startForeground(this, 101, createNotification("Tigor Co-Pilot Active"), fgsType)
        } catch (_: Exception) {
            startForeground(101, createNotification("Tigor Co-Pilot Active"))
        }
        startLocationUpdates()
        potholeRadar.start()
        startTelemetryLoop()
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1500L).build()
        try {
            fusedLocation.requestLocationUpdates(req, object : LocationCallback() {
                override fun onLocationResult(res: LocationResult) {
                    val loc = res.lastLocation ?: return
                    currentLat = loc.latitude
                    currentLng = loc.longitude
                    currentBearing = loc.bearing
                }
            }, Looper.getMainLooper())
        } catch (_: Exception) {}
    }

    private fun startTelemetryLoop() {
        val app = TigorCoPilotApp.instance
        scope.launch {
            var slowCounter = 0
            while (isActive) {
                val sim = app.prefs.simulationMode
                val state = TelemetryBus.state.value

                if (sim) {
                    simTick++
                    val speed = (32f + 16f * sin(simTick / 8.0).toFloat()).coerceAtLeast(0f)
                    val rpm = (1150 + (speed * 42).toInt()).coerceIn(820, 4200)
                    val mapKpa = (36 + (speed * 0.6f).toInt()).coerceIn(30, 95)
                    val fuelLph = TigorFuelCalculator.estimateFuelLitersPerHour(
                        rpm, mapKpa, 36, app.prefs.engineDisplacementLiters
                    )
                    currentLat += 0.00012
                    currentLng += 0.00008

                    val trip = tripManager.onTelemetryTick(currentLat, currentLng, speed, rpm, fuelLph, true)
                    val hazards = app.database.hazardDao().getAllSnapshot()
                    val (hazardText, hazardDist) = checkAheadHazard(hazards)

                    TelemetryBus.update {
                        it.copy(
                            connected = true,
                            simulated = true,
                            isParked = speed < 1f,
                            rpm = rpm,
                            speedKmh = speed,
                            throttlePct = (speed / 1.4f).coerceIn(12f, 80f),
                            coolantTempC = 86,
                            batteryVolts = 13.8f,
                            mapKpa = mapKpa,
                            instantFuelLph = fuelLph,
                            upcomingHazardText = hazardText,
                            upcomingHazardDistM = hazardDist,
                            activeTripDistanceKm = trip?.distanceKm ?: it.activeTripDistanceKm,
                            activeTripFuelLiters = trip?.fuelConsumedLiters ?: it.activeTripFuelLiters,
                            activeTripMileageKmL = trip?.mileageKmPerLiter ?: it.activeTripMileageKmL,
                            activeTripDurationSec = (trip?.drivingTimeSec ?: 0L) + (trip?.idleTimeSec ?: 0L),
                            latitude = currentLat,
                            longitude = currentLng,
                            bearingDeg = currentBearing,
                            recentHazards = hazards.take(20)
                        )
                    }
                } else {
                    if (!obdClient.isConnected && app.prefs.obdDeviceAddress.isNotBlank()) {
                        obdClient.connect(app.prefs.obdDeviceAddress)
                    }
                    if (obdClient.isConnected) {
                        val rpm = obdClient.readRpm() ?: state.rpm
                        val speed = obdClient.readSpeedKmh() ?: state.speedKmh
                        val throttle = obdClient.readThrottlePct() ?: state.throttlePct
                        val map = obdClient.readMapKpa() ?: state.mapKpa
                        var coolant = state.coolantTempC
                        var volts = state.batteryVolts
                        var stft = state.stftPct
                        var ltft = state.ltftPct
                        var dtcs = state.activeDtcs

                        if (slowCounter % 10 == 0) {
                            coolant = obdClient.readCoolantTempC() ?: coolant
                            volts = obdClient.readBatteryVolts() ?: volts
                            stft = obdClient.readFuelTrim("0106", "4106") ?: stft
                            ltft = obdClient.readFuelTrim("0107", "4107") ?: ltft
                            dtcs = obdClient.readDtcs()
                        }
                        slowCounter++

                        val fuelLph = TigorFuelCalculator.estimateFuelLitersPerHour(
                            rpm, map, state.intakeTempC, app.prefs.engineDisplacementLiters
                        )
                        val trip = tripManager.onTelemetryTick(currentLat, currentLng, speed, rpm, fuelLph, rpm > 400)

                        val nextState = state.copy(
                            connected = true,
                            simulated = false,
                            isParked = speed < 1f,
                            rpm = rpm,
                            speedKmh = speed,
                            throttlePct = throttle,
                            coolantTempC = coolant,
                            batteryVolts = volts,
                            crankingMinVolts = minOf(state.crankingMinVolts, volts),
                            stftPct = stft,
                            ltftPct = ltft,
                            mapKpa = map,
                            instantFuelLph = fuelLph,
                            activeDtcs = dtcs,
                            activeTripDistanceKm = trip?.distanceKm ?: 0.0,
                            activeTripFuelLiters = trip?.fuelConsumedLiters ?: 0.0,
                            activeTripMileageKmL = trip?.mileageKmPerLiter ?: 0.0,
                            activeTripDurationSec = (trip?.drivingTimeSec ?: 0L) + (trip?.idleTimeSec ?: 0L),
                            latitude = currentLat,
                            longitude = currentLng
                        )
                        val triage = aiEngine.evaluateOfflineRules(nextState)
                        TelemetryBus.update {
                            nextState.copy(
                                healthSeverity = triage.severity,
                                healthHeadline = triage.headline,
                                aiTriageSummary = triage.spokenAdvice
                            )
                        }
                        if (triage.severity != HealthSeverity.HEALTHY && app.prefs.voiceAlertsEnabled) {
                            voiceAlerts.speak(triage.spokenAdvice)
                            app.database.healthAlertDao().insert(
                                HealthAlertEntity(
                                    severity = triage.severity.name,
                                    code = triage.code,
                                    title = triage.headline,
                                    plainAdvice = triage.spokenAdvice
                                )
                            )
                        }
                        // Periodic Idle Acoustic Scan (every 5 minutes when idling)
                        if (rpm in 720..980 && speed < 1f && System.currentTimeMillis() - lastAcousticScanMs > 300_000L) {
                            lastAcousticScanMs = System.currentTimeMillis()
                            val report = acousticMonitor.sampleIdleHealth()
                            TelemetryBus.update { it.copy(acousticStatus = report.statusText) }
                            if (report.anomalyDetected && app.prefs.voiceAlertsEnabled) {
                                voiceAlerts.speak(report.statusText)
                            }
                        }
                    }
                }
                delay(1000L)
            }
        }
    }

    private fun checkAheadHazard(hazards: List<RoadHazardEntity>): Pair<String, Int> {
        var nearest: RoadHazardEntity? = null
        var minDist = Double.MAX_VALUE
        for (h in hazards) {
            val d = PotholeRadarEngine.distanceMeters(currentLat, currentLng, h.latitude, h.longitude)
            if (d in 15.0..180.0 && d < minDist) {
                minDist = d
                nearest = h
            }
        }
        return if (nearest != null) {
            val label = nearest.type.replace("_", " ").lowercase()
                .replaceFirstChar { it.uppercase() }
            if (minDist <= 150.0 && TigorCoPilotApp.instance.prefs.voiceAlertsEnabled) {
                voiceAlerts.speak("$label ${minDist.toInt()} meters ahead.")
            }
            Pair("$label in ${minDist.toInt()}m", minDist.toInt())
        } else {
            Pair("Road clear ahead", -1)
        }
    }

    private fun createNotification(text: String): Notification {
        val channelId = "tigor_copilot_channel"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(channelId, "Tigor Co-Pilot Telemetry", NotificationManager.IMPORTANCE_LOW)
        )
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Tigor Co-Pilot")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_tigor_logo)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        potholeRadar.stop()
        obdClient.disconnect()
        voiceAlerts.shutdown()
        runBlocking { tripManager.finishActiveTrip() }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
