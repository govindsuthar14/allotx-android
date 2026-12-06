package com.tigorcopilot.aa.car

import android.content.Intent
import android.graphics.*
import androidx.car.app.*
import androidx.car.app.model.*
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.tigorcopilot.aa.TigorCoPilotApp
import com.tigorcopilot.aa.ai.AiMechanicEngine
import com.tigorcopilot.aa.ai.VoiceAlertManager
import com.tigorcopilot.aa.core.TelemetryBus
import com.tigorcopilot.aa.data.HealthSeverity
import com.tigorcopilot.aa.service.CoPilotTelemetryService
import kotlinx.coroutines.*
import kotlin.math.*

class TigorCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    override fun onCreateSession(): Session = TigorCarSession()
}

class TigorCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        try {
            carContext.startForegroundService(Intent(carContext, CoPilotTelemetryService::class.java))
        } catch (_: Exception) {}
        return TigorCockpitScreen(carContext)
    }
}

/**
 * Hypercar OLED Digital Cockpit for the 2021 Tata Tigor XZ+ 7-inch Harman Display:
 * - Startup greeting ("Welcome to Tata Tigor. Have a very safe ride.") + needle sweep
 * - Non-overlapping Left Chronograph Speedometer (0-180) & Right Chronograph RPM (0-7k)
 * - Center 3D Highway Lane + 14-LED RPM Shift-Light Bar + Live Mileage & X-Ray strips
 */
class TigorCockpitScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val aiEngine = AiMechanicEngine()
    private val voice = VoiceAlertManager(carContext)
    private var surface: android.view.Surface? = null
    private var introProgress = 0f
    private var roadPhase = 0f

    init {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                scope.launch {
                    delay(800)
                    if (TigorCoPilotApp.instance.prefs.voiceAlertsEnabled) {
                        voice.speak("Welcome to Tata Tigor. Have a very safe ride.", force = true)
                    }
                    // Smooth 1.2s startup needle sweep (0 -> MAX -> LIVE)
                    val steps = 24
                    for (i in 1..steps) {
                        introProgress = i.toFloat() / steps
                        drawHyperCockpit()
                        delay(45)
                    }
                    introProgress = 1f
                    TelemetryBus.state.collect {
                        roadPhase = (roadPhase + 0.14f) % 1f
                        drawHyperCockpit()
                        invalidate()
                    }
                }
            }
            override fun onDestroy(owner: LifecycleOwner) {
                voice.shutdown()
                scope.cancel()
            }
        })
    }

    override fun onGetTemplate(): Template {
        val t = TelemetryBus.state.value
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder().setTitle("AI Scan").setOnClickListener {
                    scope.launch {
                        val key = TigorCoPilotApp.instance.prefs.geminiApiKey
                        val summary = aiEngine.requestGeminiDiagnosis(key, TelemetryBus.state.value)
                        TelemetryBus.update { it.copy(aiTriageSummary = summary) }
                        voice.speak(summary, force = true)
                        CarToast.makeText(carContext, summary.take(80), CarToast.LENGTH_LONG).show()
                    }
                }.build()
            )
            .addAction(Action.Builder().setTitle("Trips").setOnClickListener { screenManager.push(TigorTripsScreen(carContext)) }.build())
            .addAction(Action.Builder().setTitle("X-Ray").setOnClickListener { screenManager.push(TigorXRayScreen(carContext)) }.build())
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .setNavigationInfo(
                RoutingInfo.Builder()
                    .setLoading(false)
                    .setCurrentStep(
                        Step.Builder("${t.healthHeadline} • ${t.upcomingHazardText}")
                            .setManeuver(Maneuver.Builder(Maneuver.TYPE_STRAIGHT).build())
                            .build(),
                        Distance.create(if (t.upcomingHazardDistM > 0) t.upcomingHazardDistM.toDouble() else 0.0, Distance.UNIT_METERS)
                    )
                    .build()
            )
            .build()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        surface = surfaceContainer.surface
        drawHyperCockpit()
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        surface = null
    }

    private fun drawHyperCockpit() {
        val s = surface ?: return
        if (!s.isValid) return
        val canvas = try { s.lockCanvas(null) } catch (_: Exception) { return }
        try {
            val t = TelemetryBus.state.value
            val w = canvas.width.toFloat()
            val h = canvas.height.toFloat()

            canvas.drawColor(Color.parseColor("#03050A"))

            val accent = when (t.healthSeverity) {
                HealthSeverity.HEALTHY -> Color.parseColor("#00E5FF")
                HealthSeverity.SERVICE_SOON -> Color.parseColor("#FFB020")
                HealthSeverity.PULL_OVER_NOW -> Color.parseColor("#FF2A55")
            }
            val green = Color.parseColor("#00FF9D")

            // 1. Center 3D Perspective Night Highway (Strictly Between Dials)
            val cx = w * 0.5f
            val topY = h * 0.30f
            val botY = h * 0.96f
            val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent; strokeWidth = 4f }
            canvas.drawLine(cx - w * 0.04f, topY, cx - w * 0.16f, botY, railPaint)
            canvas.drawLine(cx + w * 0.04f, topY, cx + w * 0.16f, botY, railPaint)

            val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#94A3B8"); strokeWidth = 3f }
            for (i in 0..5) {
                val p1 = ((i / 6f) + roadPhase) % 1f
                val p2 = min(1f, p1 + 0.08f)
                canvas.drawLine(cx, topY + (botY - topY) * p1 * p1, cx, topY + (botY - topY) * p2 * p2, dashPaint)
            }

            // 2. Top 14-LED Formula Shift Light Bar
            val sweepMult = if (introProgress < 1f) (if (introProgress < 0.5f) introProgress * 2f else (1f - introProgress) * 2f) else -1f
            val dispSpeed = if (sweepMult >= 0f) sweepMult * 180f else t.speedKmh
            val dispRpm = if (sweepMult >= 0f) (sweepMult * 7000f).toInt() else t.rpm

            val segCount = 14
            val barW = w * 0.34f
            val barStart = cx - barW / 2f
            val litSegs = ((dispRpm / 6800f) * segCount).toInt().coerceIn(0, segCount)
            val ledPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            for (i in 0 until segCount) {
                val x = barStart + i * (barW / segCount)
                ledPaint.color = when {
                    i >= litSegs -> Color.parseColor("#1E293B")
                    i >= 11 -> Color.parseColor("#FF2A55")
                    i >= 8 -> Color.parseColor("#FFB020")
                    else -> green
                }
                canvas.drawRoundRect(x + 2f, h * 0.24f, x + (barW / segCount) - 3f, h * 0.265f, 4f, 4f, ledPaint)
            }

            // 3. Left Chronograph Speedometer (0-180 km/h) & Right Chronograph RPM (0-7k)
            val dialR = min(w * 0.145f, h * 0.26f)
            drawChronoDial(canvas, w * 0.19f, h * 0.57f, dialR, dispSpeed / 180f, "${dispSpeed.toInt()}", "KM/H", accent)
            val rpmCol = if (dispRpm > 5400) Color.parseColor("#FF2A55") else green
            drawChronoDial(canvas, w * 0.81f, h * 0.57f, dialR, dispRpm / 7000f, String.format("%.1f", dispRpm / 1000f), "x1000 RPM", rpmCol)

            // 4. Bottom Glass Telemetry Strip (Mileage + Fuel + Coolant + Battery)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = h * 0.042f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = green; textSize = h * 0.044f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
            canvas.drawText(String.format("%.1f km/L • %.2f L • %.1f km", t.activeTripMileageKmL, t.activeTripFuelLiters, t.activeTripDistanceKm), w * 0.19f, h * 0.91f, subPaint)
            canvas.drawText(String.format("%d°C • %.1fV • %s", t.coolantTempC, t.batteryVolts, t.acousticStatus.take(16)), w * 0.81f, h * 0.91f, textPaint)
        } finally {
            s.unlockCanvasAndPost(canvas)
        }
    }

    private fun drawChronoDial(canvas: Canvas, cx: Float, cy: Float, r: Float, pct: Float, bigText: String, unit: String, accentColor: Int) {
        val clamped = pct.coerceIn(0f, 1f)
        val bezel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B"); style = Paint.Style.FILL }
        val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#070B14"); style = Paint.Style.FILL }
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B"); style = Paint.Style.STROKE; strokeWidth = 10f; strokeCap = Paint.Cap.ROUND }
        val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor; style = Paint.Style.STROKE; strokeWidth = 10f; strokeCap = Paint.Cap.ROUND }
        val needle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 5f; strokeCap = Paint.Cap.ROUND }
        val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = r * 0.48f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#94A3B8"); textSize = r * 0.18f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }

        canvas.drawCircle(cx, cy, r + 8f, bezel)
        canvas.drawCircle(cx, cy, r + 2f, face)

        val rect = RectF(cx - r + 10f, cy - r + 10f, cx + r - 10f, cy + r - 10f)
        canvas.drawArc(rect, 135f, 270f, false, track)
        canvas.drawArc(rect, 135f, 270f * clamped, false, arc)

        val angRad = Math.toRadians((135.0 + 270.0 * clamped))
        canvas.drawLine(cx, cy, cx + (cos(angRad) * (r - 18f)).toFloat(), cy + (sin(angRad) * (r - 18f)).toFloat(), needle)
        canvas.drawCircle(cx, cy, 10f, bezel)

        canvas.drawText(bigText, cx, cy + r * 0.56f, valPaint)
        canvas.drawText(unit, cx, cy + r * 0.78f, unitPaint)
    }
}

class TigorXRayScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val t = TelemetryBus.state.value
        val pane = Pane.Builder()
            .addRow(Row.Builder().setTitle("Health: ${t.healthHeadline}").addText(t.aiTriageSummary).build())
            .addRow(Row.Builder().setTitle("Coolant ${t.coolantTempC}°C  |  Battery ${String.format("%.1f", t.batteryVolts)}V")
                .addText("STFT ${String.format("%+.1f", t.stftPct)}% • LTFT ${String.format("%+.1f", t.ltftPct)}%").build())
            .addRow(Row.Builder().setTitle("Acoustic Monitor").addText(t.acousticStatus).build())
            .build()

        return PaneTemplate.Builder(pane)
            .setTitle("Tigor XZ+ X-Ray Diagnostics")
            .setHeaderAction(Action.BACK)
            .build()
    }
}

class TigorTripsScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val t = TelemetryBus.state.value
        val mins = t.activeTripDurationSec / 60
        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle("Active Trip: ${String.format("%.1f", t.activeTripDistanceKm)} km")
                    .addText("Mileage: ${String.format("%.1f", t.activeTripMileageKmL)} km/L • Fuel: ${String.format("%.2f", t.activeTripFuelLiters)} L • ${mins} min")
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle("Road Hazards Mapped")
                    .addText("${t.recentHazards.size} potholes & speed breakers logged")
                    .build()
            )
            .build()

        return ListTemplate.Builder()
            .setTitle("Daily Trips & Mileage")
            .setHeaderAction(Action.BACK)
            .setSingleList(list)
            .build()
    }
}
