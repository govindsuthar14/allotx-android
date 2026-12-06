# Tigor Co-Pilot — Android Auto All-in-One Suite (2021 Tata Tigor XZ+)

All 4 phases + Daily Trip Mileage Recorder + Driving-Safe Media / Parked-Mode YouTube Hub in one Kotlin Android Studio project, tuned for the **2021 Tata Tigor XZ+ 7-inch Harman touchscreen** and **1.2L Revotron BS6** engine.

## Features Included
1. **Phase 1 — Live OBD-II "X-Ray" & AI Mechanic (`ObdElm327Client`, `AiMechanicEngine`)**:
   - Classic Bluetooth SPP client for ELM327 v1.5 adapters.
   - Instant offline safety rules (coolant overheat, alternator voltage dip, cranking dip, fuel trim drift, DTC severity grading) + Gemini API deep mechanical triage.
   - Built-in **Simulation Mode** to test every screen before plugging into your car.
2. **Phase 2 — Acoustic & Pothole Suspension Radar (`PotholeRadarEngine`)**:
   - 50 Hz world-vertical Z-axis IMU classifier (mount-angle independent) cross-checked with OBD-II speed.
   - Auto-fingerprints potholes, speed breakers, and rough patches into Room/SQLite with 150 m spoken warnings.
3. **Phase 3 — Idle Acoustic Anomaly Monitor (`AcousticAnomalyMonitor`)**:
   - Short 2-second Goertzel spectral checks at steady idle for belt squeal and rhythmic knock.
4. **Phase 4 — Cloud Sync & Smoothest Route Scorer (`SmoothestRouteEngine`)**:
   - Optional Supabase PostGIS hazard sync + OSRM alternative route smoothness scoring.
5. **Auto Daily Trip & Mileage Recorder (`TripTrackingManager`)**:
   - Starts automatically on ignition-on/AA connect, finalizes 45 s after ignition-off.
   - Calibrated Speed-Density fuel calculator for the 1.2L (1199cc) Revotron petrol engine: logs GPS route, trip-wise distance (km), fuel consumed (litres), mileage (km/L), driving vs. idle time, and daily summaries.
6. **Media & Parked-Mode YouTube (`CoPilotMediaService`, `ParkedYouTubeTab`)**:
   - Steering-wheel audio controls via `MediaBrowserServiceCompat` while driving + full YouTube WebView automatically unlocked when parked.

## How to Build the APK
### Option A — Android Studio (Local, 2 minutes)
1. Unzip `TigorCoPilot_AndroidAuto_Project.zip` and open the folder in **Android Studio (Ladybug / Koala or newer)**.
2. Wait for Gradle Sync to finish.
3. Go to **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. Copy `app/build/outputs/apk/debug/app-debug.apk` to your phone and install.

### Option B — One-Click Cloud Build via GitHub Actions (No Android Studio needed)
1. Push this folder to a new GitHub repository.
2. Open the **Actions** tab → run **Build Tigor Co-Pilot APK**.
3. Download the compiled `TigorCoPilot-debug-apk` zip from the workflow artifacts.

## Installing on Your 2021 Tata Tigor XZ+
1. On your phone, open **Android Auto Settings** → tap **Version** 10 times to enable **Developer Mode**.
2. Tap the top-right menu → **Developer Settings** → enable **Unknown Sources**.
3. Pair a low-profile **ELM327 v1.5 Bluetooth** adapter in your Tigor's OBD-II port (behind the fuse-box flap under the steering wheel) and enter its MAC address in the app's **Setup** tab.
4. Plug your phone into the Tigor's USB port and launch **Tigor Co-Pilot** on the 7-inch Harman display.
