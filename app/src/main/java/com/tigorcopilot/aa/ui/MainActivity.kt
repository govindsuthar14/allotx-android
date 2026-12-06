package com.tigorcopilot.aa.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.tigorcopilot.aa.TigorCoPilotApp
import com.tigorcopilot.aa.ai.AiMechanicEngine
import com.tigorcopilot.aa.core.LiveTelemetry
import com.tigorcopilot.aa.core.TelemetryBus
import com.tigorcopilot.aa.data.HealthSeverity
import com.tigorcopilot.aa.data.RoadHazardEntity
import com.tigorcopilot.aa.data.TripEntity
import com.tigorcopilot.aa.service.CoPilotTelemetryService
import kotlinx.coroutines.launch

private val BgObsidian = Color(0xFF0B0F17)
private val CardSlate = Color(0xFF141B29)
private val AccentCyan = Color(0xFF00D4FF)
private val AccentGreen = Color(0xFF00E676)
private val AccentAmber = Color(0xFFFFB020)
private val AccentRed = Color(0xFFFF3B5C)
private val MutedText = Color(0xFF8FA3BF)

class MainActivity : ComponentActivity() {
    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        startForegroundService(Intent(this, CoPilotTelemetryService::class.java))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permLauncher.launch(perms)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgObsidian,
                    surface = CardSlate,
                    primary = AccentCyan
                )
            ) {
                TigorCoPilotRoot()
            }
        }
    }
}

@Composable
fun TigorCoPilotRoot() {
    var selectedTab by remember { mutableIntStateOf(0) }
    val telemetry by TelemetryBus.state.collectAsState()
    val trips by TigorCoPilotApp.instance.database.tripDao().observeAllTrips().collectAsState(initial = emptyList())
    val hazards by TigorCoPilotApp.instance.database.hazardDao().observeAll().collectAsState(initial = emptyList())

    Scaffold(
        containerColor = BgObsidian,
        bottomBar = {
            NavigationBar(containerColor = CardSlate) {
                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Speed, "Cockpit") }, label = { Text("Cockpit") })
                NavigationBarItem(selected = selectedTab == 1, onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Route, "Trips") }, label = { Text("Trips") })
                NavigationBarItem(selected = selectedTab == 2, onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Warning, "Radar") }, label = { Text("Radar") })
                NavigationBarItem(selected = selectedTab == 3, onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.PlayCircle, "Media") }, label = { Text("Parked YT") })
                NavigationBarItem(selected = selectedTab == 4, onClick = { selectedTab = 4 },
                    icon = { Icon(Icons.Default.Settings, "Setup") }, label = { Text("Setup") })
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (selectedTab) {
                0 -> CockpitTab(telemetry)
                1 -> TripsTab(trips)
                2 -> RadarTab(hazards)
                3 -> ParkedYouTubeTab(telemetry.isParked)
                4 -> SetupTab()
            }
        }
    }
}

@Composable
fun CockpitTab(t: LiveTelemetry) {
    val scope = rememberCoroutineScope()
    val aiEngine = remember { AiMechanicEngine() }
    val statusColor = when (t.healthSeverity) {
        HealthSeverity.HEALTHY -> AccentGreen
        HealthSeverity.SERVICE_SOON -> AccentAmber
        HealthSeverity.PULL_OVER_NOW -> AccentRed
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("TATA TIGOR XZ+ CO-PILOT", color = AccentCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(
                if (t.simulated) "Live Simulation Mode" else "OBD-II Connected",
                color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold
            )
        }
        item {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(Brush.horizontalGradient(listOf(CardSlate, Color(0xFF1A2538))))
                    .border(1.5.dp, statusColor, RoundedCornerShape(20.dp))
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(t.healthHeadline, color = statusColor, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(t.aiTriageSummary, color = Color.White, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                val summary = aiEngine.requestGeminiDiagnosis(
                                    TigorCoPilotApp.instance.prefs.geminiApiKey, t
                                )
                                TelemetryBus.update { it.copy(aiTriageSummary = summary) }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
                    ) {
                        Text("Run AI Mechanic Deep Triage", color = BgObsidian, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile("SPEED", "${t.speedKmh.toInt()} km/h", "${t.rpm} RPM", Modifier.weight(1f))
                MetricTile("MILEAGE", String.format("%.1f km/L", t.activeTripMileageKmL),
                    String.format("%.2f L used", t.activeTripFuelLiters), Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile("COOLANT", "${t.coolantTempC}°C", "STFT ${String.format("%+.1f", t.stftPct)}%", Modifier.weight(1f))
                MetricTile("BATTERY", String.format("%.1f V", t.batteryVolts), "Crank min ${String.format("%.1f", t.crankingMinVolts)}V", Modifier.weight(1f))
            }
        }
        item {
            MetricTile("ROAD & ACOUSTIC RADAR", t.upcomingHazardText, t.acousticStatus, Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun MetricTile(label: String, value: String, sub: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(CardSlate).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, color = MutedText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(sub, color = AccentCyan, fontSize = 12.sp)
    }
}

@Composable
fun TripsTab(trips: List<TripEntity>) {
    val grouped = trips.groupBy { it.dateKey }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("DAILY TRIPS & MILEAGE LOG", color = AccentCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("Auto-tracked from Ignition On to Off", color = MutedText, fontSize = 13.sp)
        }
        grouped.forEach { (date, dayTrips) ->
            val dayKm = dayTrips.sumOf { it.distanceKm }
            val dayFuel = dayTrips.sumOf { it.fuelConsumedLiters }
            val dayAvg = if (dayFuel > 0.01) dayKm / dayFuel else 0.0
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF1A2538)).padding(14.dp)) {
                    Text("Date: $date  (${dayTrips.size} trips)", color = AccentGreen, fontWeight = FontWeight.Bold)
                    Text(
                        String.format("Daily Total: %.1f km • %.2f L • Avg %.1f km/L", dayKm, dayFuel, dayAvg),
                        color = Color.White, fontSize = 14.sp
                    )
                }
            }
            items(dayTrips) { trip ->
                val mins = (trip.drivingTimeSec + trip.idleTimeSec) / 60
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardSlate).padding(14.dp)) {
                    Text(
                        String.format("Trip #${trip.id}: %.2f km  |  %.1f km/L", trip.distanceKm, trip.mileageKmPerLiter),
                        color = Color.White, fontWeight = FontWeight.Bold
                    )
                    Text(
                        String.format("Fuel: %.2f L • Time: %d min • Max: %d km/h • Impacts: %d",
                            trip.fuelConsumedLiters, mins, trip.maxSpeedKmh.toInt(), trip.harshImpacts),
                        color = MutedText, fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
fun RadarTab(hazards: List<RoadHazardEntity>) {
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("POTHOLE & SPEED-BREAKER RADAR", color = AccentAmber, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("${hazards.size} road hazards fingerprinted via 50 Hz IMU", color = MutedText, fontSize = 13.sp)
        }
        items(hazards) { h ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardSlate).padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(h.type.replace("_", " "), color = AccentAmber, fontWeight = FontWeight.Bold)
                    Text(String.format("Lat %.5f, Lng %.5f • Hits: %d", h.latitude, h.longitude, h.hitCount), color = MutedText, fontSize = 12.sp)
                }
                Text(String.format("%.2f G", h.peakG), color = Color.White, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ParkedYouTubeTab(isParked: Boolean) {
    if (!isParked) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.DirectionsCar, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(56.dp))
                Text("Video Paused While Driving", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    "For road safety, YouTube video unlocks automatically when your Tigor is parked. Use the Android Auto Media tab for audio controls while moving.",
                    color = MutedText, fontSize = 14.sp
                )
            }
        }
    } else {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    webViewClient = WebViewClient()
                    webChromeClient = WebChromeClient()
                    loadUrl("https://m.youtube.com")
                }
            }
        )
    }
}

@Composable
fun SetupTab() {
    val prefs = TigorCoPilotApp.instance.prefs
    var simMode by remember { mutableStateOf(prefs.simulationMode) }
    var voiceEnabled by remember { mutableStateOf(prefs.voiceAlertsEnabled) }
    var mac by remember { mutableStateOf(prefs.obdDeviceAddress) }
    var geminiKey by remember { mutableStateOf(prefs.geminiApiKey) }
    var supaUrl by remember { mutableStateOf(prefs.supabaseUrl) }

    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Text("TIGOR XZ+ 2021 CONFIGURATION", color = AccentCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Simulation Mode (Test without car)", color = Color.White)
                Switch(checked = simMode, onCheckedChange = { simMode = it; prefs.simulationMode = it })
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Spoken Voice Alerts (Audio Ducking)", color = Color.White)
                Switch(checked = voiceEnabled, onCheckedChange = { voiceEnabled = it; prefs.voiceAlertsEnabled = it })
            }
        }
        item {
            OutlinedTextField(
                value = mac, onValueChange = { mac = it; prefs.obdDeviceAddress = it },
                label = { Text("ELM327 Bluetooth MAC (e.g. 00:1D:A5:68:98:8B)") },
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            OutlinedTextField(
                value = geminiKey, onValueChange = { geminiKey = it; prefs.geminiApiKey = it },
                label = { Text("Gemini API Key (AI Mechanic Triage)") },
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            OutlinedTextField(
                value = supaUrl, onValueChange = { supaUrl = it; prefs.supabaseUrl = it },
                label = { Text("Supabase URL (Optional Cloud Hazard Sync)") },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
