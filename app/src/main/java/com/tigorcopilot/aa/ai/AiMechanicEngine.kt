package com.tigorcopilot.aa.ai

import com.tigorcopilot.aa.core.LiveTelemetry
import com.tigorcopilot.aa.data.HealthSeverity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TriageResult(
    val severity: HealthSeverity,
    val headline: String,
    val spokenAdvice: String,
    val code: String
)

class AiMechanicEngine {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /**
     * Zero-latency offline safety triage rules. Runs continuously without internet.
     */
    fun evaluateOfflineRules(t: LiveTelemetry): TriageResult {
        if (t.coolantTempC >= 104) {
            return TriageResult(
                severity = HealthSeverity.PULL_OVER_NOW,
                headline = "Engine Overheating (${t.coolantTempC}°C)",
                spokenAdvice = "Warning. Coolant temperature is ${t.coolantTempC} degrees. Pull over safely and switch off the AC.",
                code = "COOLANT_HIGH"
            )
        }
        if (t.rpm > 600 && t.batteryVolts in 5.0f..12.5f) {
            return TriageResult(
                severity = HealthSeverity.SERVICE_SOON,
                headline = "Alternator Dip (${String.format("%.1f", t.batteryVolts)}V)",
                spokenAdvice = "Your alternator voltage is dipping to ${String.format("%.1f", t.batteryVolts)} volts under load. Battery or charging check recommended within a week.",
                code = "ALT_DIP"
            )
        }
        if (t.crankingMinVolts in 5.0f..9.8f) {
            return TriageResult(
                severity = HealthSeverity.SERVICE_SOON,
                headline = "Weak Battery Cranking (${String.format("%.1f", t.crankingMinVolts)}V)",
                spokenAdvice = "Battery voltage dropped sharply during start. Consider a battery health test soon.",
                code = "BATT_CRANK_LOW"
            )
        }
        if (kotlin.math.abs(t.ltftPct) > 12f) {
            return TriageResult(
                severity = HealthSeverity.SERVICE_SOON,
                headline = "Fuel Trim Drift (${String.format("%+.1f", t.ltftPct)}%)",
                spokenAdvice = "Long term fuel trim is drifting. Possible air filter clog, vacuum leak, or injector cleaning needed.",
                code = "LTFT_DRIFT"
            )
        }
        if (t.activeDtcs.isNotEmpty()) {
            val critical = t.activeDtcs.any { it.startsWith("P030") || it.startsWith("P0217") }
            return TriageResult(
                severity = if (critical) HealthSeverity.PULL_OVER_NOW else HealthSeverity.SERVICE_SOON,
                headline = "Fault Code ${t.activeDtcs.first()}",
                spokenAdvice = if (critical)
                    "Critical engine fault ${t.activeDtcs.first()} detected. Reduce speed and pull over safely."
                else
                    "Fault code ${t.activeDtcs.first()} logged. Safe to finish your drive, schedule a workshop scan.",
                code = t.activeDtcs.first()
            )
        }
        return TriageResult(
            severity = HealthSeverity.HEALTHY,
            headline = "All Systems Nominal",
            spokenAdvice = "Tigor 1.2L Revotron running smoothly. Coolant ${t.coolantTempC} degrees, battery ${String.format("%.1f", t.batteryVolts)} volts.",
            code = "OK"
        )
    }

    /**
     * Deep AI Mechanic analysis using Gemini API (only sends compact JSON snapshot).
     */
    suspend fun requestGeminiDiagnosis(apiKey: String, t: LiveTelemetry): String = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext evaluateOfflineRules(t).spokenAdvice
        }
        val prompt = """
            You are an expert automotive mechanic analyzing live OBD-II telemetry from a 2021 Tata Tigor XZ+ (1.2L 3-cyl Revotron petrol).
            Telemetry:
            - RPM: ${t.rpm}, Speed: ${t.speedKmh} km/h, Coolant: ${t.coolantTempC} C
            - Battery: ${t.batteryVolts} V (Crank min: ${t.crankingMinVolts} V)
            - Fuel Trims: STFT ${t.stftPct}%, LTFT ${t.ltftPct}%
            - Acoustic Idle Check: ${t.acousticStatus}
            - Active DTCs: ${if (t.activeDtcs.isEmpty()) "None" else t.activeDtcs.joinToString(", ")}
            Give a 2-sentence spoken driver triage: first say if it is safe to drive, then give the most likely mechanical cause or reassurance.
        """.trimIndent()

        val bodyJson = JSONObject().put(
            "contents", JSONArray().put(
                JSONObject().put(
                    "parts", JSONArray().put(JSONObject().put("text", prompt))
                )
            )
        )

        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return@withContext try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext evaluateOfflineRules(t).spokenAdvice
                val root = JSONObject(resp.body?.string() ?: "")
                root.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
                    .trim()
            }
        } catch (_: Exception) {
            evaluateOfflineRules(t).spokenAdvice
        }
    }
}
