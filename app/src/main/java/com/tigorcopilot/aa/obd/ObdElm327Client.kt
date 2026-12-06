package com.tigorcopilot.aa.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.UUID

/**
 * Classic Bluetooth SPP (RFCOMM) client for ELM327 v1.5 adapters
 * tested with Tata Tigor BS6 (ISO 15765-4 CAN 11-bit 500kbaud).
 */
class ObdElm327Client(private val context: Context) {
    private val sppUuid = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
    private var output: OutputStream? = null
    private var reader: BufferedReader? = null

    val isConnected: Boolean get() = socket?.isConnected == true

    @SuppressLint("MissingPermission")
    suspend fun connect(macAddress: String): Boolean = withContext(Dispatchers.IO) {
        disconnect()
        if (macAddress.isBlank()) return@withContext false
        return@withContext try {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val adapter: BluetoothAdapter = bm.adapter ?: return@withContext false
            val device = adapter.getRemoteDevice(macAddress)
            val sock = device.createRfcommSocketToServiceRecord(sppUuid)
            adapter.cancelDiscovery()
            sock.connect()
            socket = sock
            output = sock.outputStream
            reader = BufferedReader(InputStreamReader(sock.inputStream))
            initElm327()
            true
        } catch (_: Exception) {
            disconnect()
            false
        }
    }

    private suspend fun initElm327() {
        sendCommand("ATZ")    // Reset
        sendCommand("ATE0")   // Echo off
        sendCommand("ATL0")   // Linefeeds off
        sendCommand("ATS0")   // Spaces off
        sendCommand("ATSP0")  // Auto-detect CAN protocol
    }

    suspend fun sendCommand(cmd: String): String = withContext(Dispatchers.IO) {
        val out = output ?: return@withContext ""
        val inp = reader ?: return@withContext ""
        return@withContext try {
            out.write("$cmd\r".toByteArray())
            out.flush()
            val sb = StringBuilder()
            var ch: Int
            while (inp.read().also { ch = it } != -1) {
                if (ch.toChar() == '>') break
                sb.append(ch.toChar())
            }
            sb.toString().replace("\r", "").replace("\n", "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    suspend fun readRpm(): Int? {
        val raw = sendCommand("010C")
        val bytes = parseHexBytes(raw, "410C", 2) ?: return null
        return ((bytes[0] * 256) + bytes[1]) / 4
    }

    suspend fun readSpeedKmh(): Float? {
        val raw = sendCommand("010D")
        val bytes = parseHexBytes(raw, "410D", 1) ?: return null
        return bytes[0].toFloat()
    }

    suspend fun readThrottlePct(): Float? {
        val raw = sendCommand("0111")
        val bytes = parseHexBytes(raw, "4111", 1) ?: return null
        return (bytes[0] * 100f) / 255f
    }

    suspend fun readCoolantTempC(): Int? {
        val raw = sendCommand("0105")
        val bytes = parseHexBytes(raw, "4105", 1) ?: return null
        return bytes[0] - 40
    }

    suspend fun readMapKpa(): Int? {
        val raw = sendCommand("010B")
        val bytes = parseHexBytes(raw, "410B", 1) ?: return null
        return bytes[0]
    }

    suspend fun readIntakeTempC(): Int? {
        val raw = sendCommand("010F")
        val bytes = parseHexBytes(raw, "410F", 1) ?: return null
        return bytes[0] - 40
    }

    suspend fun readFuelTrim(pid: String, header: String): Float? {
        val raw = sendCommand(pid)
        val bytes = parseHexBytes(raw, header, 1) ?: return null
        return ((bytes[0] - 128) * 100f) / 128f
    }

    suspend fun readBatteryVolts(): Float? {
        val raw = sendCommand("ATRV").replace("V", "", ignoreCase = true)
        return raw.toFloatOrNull()
    }

    suspend fun readDtcs(): List<String> {
        val raw = sendCommand("03")
        val idx = raw.indexOf("43")
        if (idx == -1) return emptyList()
        val payload = raw.substring(idx + 2)
        val dtcs = mutableListOf<String>()
        var i = 0
        while (i + 4 <= payload.length) {
            val chunk = payload.substring(i, i + 4)
            if (chunk != "0000") {
                val firstNibble = chunk[0].digitToIntOrNull(16) ?: 0
                val prefix = when (firstNibble shr 2) {
                    0 -> "P"
                    1 -> "C"
                    2 -> "B"
                    else -> "U"
                }
                val secondChar = (firstNibble and 0x03).toString()
                dtcs.add(prefix + secondChar + chunk.substring(1))
            }
            i += 4
        }
        return dtcs
    }

    private fun parseHexBytes(raw: String, header: String, count: Int): IntArray? {
        val idx = raw.indexOf(header)
        if (idx == -1) return null
        val start = idx + header.length
        if (raw.length < start + count * 2) return null
        return IntArray(count) { i ->
            raw.substring(start + i * 2, start + i * 2 + 2).toIntOrNull(16) ?: return null
        }
    }

    fun disconnect() {
        try { reader?.close() } catch (_: Exception) {}
        try { output?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        reader = null
        output = null
        socket = null
    }
}

/**
 * Speed-Density fuel consumption estimator calibrated for the
 * 2021 Tata Tigor XZ+ 1.2L (1199cc) 3-cylinder Revotron petrol engine.
 */
object TigorFuelCalculator {
    private const val R_SPECIFIC_AIR = 8.314462618 // J/(mol*K)
    private const val MOLAR_MASS_AIR = 28.97       // g/mol
    private const val PETROL_AFR = 14.7            // Stoichiometric Air-Fuel Ratio
    private const val PETROL_DENSITY_GPL = 745.0   // g/L
    private const val VOLUMETRIC_EFFICIENCY = 0.82 // Typical naturally aspirated 1.2L Revotron

    fun estimateFuelLitersPerHour(
        rpm: Int,
        mapKpa: Int,
        intakeTempC: Int,
        displacementLiters: Float = 1.199f
    ): Double {
        if (rpm <= 0) return 0.0
        val iatKelvin = intakeTempC + 273.15
        val imap = (rpm * mapKpa) / iatKelvin
        val mafGramsPerSec = (imap / 120.0) * VOLUMETRIC_EFFICIENCY * displacementLiters * (MOLAR_MASS_AIR / R_SPECIFIC_AIR)
        val fuelGramsPerSec = mafGramsPerSec / PETROL_AFR
        val litersPerSec = fuelGramsPerSec / PETROL_DENSITY_GPL
        return (litersPerSec * 3600.0).coerceIn(0.35, 18.0)
    }
}
