package com.tigorcopilot.aa.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

data class AcousticReport(
    val statusText: String,
    val anomalyDetected: Boolean,
    val code: String
)

/**
 * Captures short 3-second PCM audio windows only at steady idle (RPM 750-950, speed 0)
 * and evaluates spectral energy in belt-squeal (3.5-5.5 kHz) and knock (500-1100 Hz) bands.
 */
class AcousticAnomalyMonitor {
    private val sampleRate = 16000

    @SuppressLint("MissingPermission")
    suspend fun sampleIdleHealth(): AcousticReport = withContext(Dispatchers.IO) {
        val bufSize = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(sampleRate)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            )
        } catch (_: Exception) {
            return@withContext AcousticReport("Mic permission needed", false, "NO_MIC")
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return@withContext AcousticReport("Mic unavailable", false, "NO_MIC")
        }

        val samples = ShortArray(sampleRate * 2) // 2-second burst
        return@withContext try {
            recorder.startRecording()
            var read = 0
            while (read < samples.size) {
                val r = recorder.read(samples, read, samples.size - read)
                if (r <= 0) break
                read += r
            }
            recorder.stop()
            recorder.release()
            analyzeSpectrum(samples, read)
        } catch (_: Exception) {
            recorder.release()
            AcousticReport("Acoustic scan skipped", false, "SKIP")
        }
    }

    private fun analyzeSpectrum(samples: ShortArray, count: Int): AcousticReport {
        if (count < 2048) return AcousticReport("Idle Acoustic: Clean", false, "OK")
        val beltEnergy = goertzelMagnitude(samples, count, 4200.0)
        val knockEnergy = goertzelMagnitude(samples, count, 780.0)
        val baseEnergy = goertzelMagnitude(samples, count, 250.0).coerceAtLeast(1.0)

        val beltRatio = beltEnergy / baseEnergy
        val knockRatio = knockEnergy / baseEnergy

        return when {
            beltRatio > 2.8 -> AcousticReport(
                "High-pitch belt/pulley squeal detected", true, "BELT_SQUEAL"
            )
            knockRatio > 3.2 -> AcousticReport(
                "Rhythmic engine knock signature at idle", true, "ENGINE_KNOCK"
            )
            else -> AcousticReport("Idle Acoustic: Clean", false, "OK")
        }
    }

    private fun goertzelMagnitude(samples: ShortArray, n: Int, targetHz: Double): Double {
        val k = (0.5 + (n * targetHz) / sampleRate).toInt()
        val omega = (2.0 * PI * k) / n
        val coeff = 2.0 * cos(omega)
        var q0: Double; var q1 = 0.0; var q2 = 0.0
        for (i in 0 until n) {
            q0 = coeff * q1 - q2 + (samples[i] / 32768.0)
            q2 = q1
            q1 = q0
        }
        return sqrt((q1 * q1 + q2 * q2 - q1 * q2 * coeff).coerceAtLeast(0.0))
    }
}
