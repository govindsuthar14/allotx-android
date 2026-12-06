package com.tigorcopilot.aa.data

import android.content.Context

class CoPilotPrefs(context: Context) {
    private val sp = context.getSharedPreferences("tigor_copilot_prefs", Context.MODE_PRIVATE)

    var obdDeviceAddress: String
        get() = sp.getString("obd_address", "") ?: ""
        set(v) = sp.edit().putString("obd_address", v).apply()

    var obdDeviceName: String
        get() = sp.getString("obd_name", "ELM327 (Not Paired)") ?: "ELM327 (Not Paired)"
        set(v) = sp.edit().putString("obd_name", v).apply()

    var simulationMode: Boolean
        get() = sp.getBoolean("sim_mode", true)
        set(v) = sp.edit().putBoolean("sim_mode", v).apply()

    var geminiApiKey: String
        get() = sp.getString("gemini_api_key", "") ?: ""
        set(v) = sp.edit().putString("gemini_api_key", v).apply()

    var supabaseUrl: String
        get() = sp.getString("supabase_url", "") ?: ""
        set(v) = sp.edit().putString("supabase_url", v).apply()

    var supabaseAnonKey: String
        get() = sp.getString("supabase_anon_key", "") ?: ""
        set(v) = sp.edit().putString("supabase_anon_key", v).apply()

    var voiceAlertsEnabled: Boolean
        get() = sp.getBoolean("voice_alerts", true)
        set(v) = sp.edit().putBoolean("voice_alerts", v).apply()

    // Tata Tigor XZ+ 2021 Petrol Revotron 1.2L defaults
    var engineDisplacementLiters: Float
        get() = sp.getFloat("engine_disp_l", 1.199f)
        set(v) = sp.edit().putFloat("engine_disp_l", v).apply()

    var fuelPricePerLiter: Float
        get() = sp.getFloat("fuel_price", 96.5f)
        set(v) = sp.edit().putFloat("fuel_price", v).apply()
}
