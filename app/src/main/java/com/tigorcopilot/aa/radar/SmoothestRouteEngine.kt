package com.tigorcopilot.aa.radar

import com.tigorcopilot.aa.data.HazardDao
import com.tigorcopilot.aa.data.RoadHazardEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class RouteOption(
    val name: String,
    val distanceKm: Double,
    val durationMin: Int,
    val hazardCount: Int,
    val roughnessScore: Double,
    val isRecommendedSmoothest: Boolean = false
)

class SmoothestRouteEngine(private val hazardDao: HazardDao) {
    private val http = OkHttpClient()

    /**
     * Syncs locally detected hazards to a Supabase PostGIS REST endpoint (optional).
     */
    suspend fun syncHazardsToCloud(supabaseUrl: String, anonKey: String) = withContext(Dispatchers.IO) {
        if (supabaseUrl.isBlank() || anonKey.isBlank()) return@withContext
        val unsynced = hazardDao.getUnsynced()
        if (unsynced.isEmpty()) return@withContext

        for (h in unsynced) {
            val payload = JSONObject()
                .put("geohash", h.geohash)
                .put("latitude", h.latitude)
                .put("longitude", h.longitude)
                .put("hazard_type", h.type)
                .put("peak_g", h.peakG)
                .put("hit_count", h.hitCount)

            val req = Request.Builder()
                .url("${supabaseUrl.trimEnd('/')}/rest/v1/road_hazards")
                .addHeader("apikey", anonKey)
                .addHeader("Authorization", "Bearer $anonKey")
                .addHeader("Prefer", "resolution=merge-duplicates")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            try {
                http.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) hazardDao.markSynced(h.id)
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Queries OSRM for alternative routes and scores each route against
     * recorded potholes & speed breakers to highlight the Smoothest Route.
     */
    suspend fun evaluateSmoothestRoutes(
        startLat: Double, startLng: Double,
        endLat: Double, endLng: Double
    ): List<RouteOption> = withContext(Dispatchers.IO) {
        val hazards = hazardDao.getAllSnapshot()
        val url = "https://router.project-osrm.org/route/v1/driving/" +
            "$startLng,$startLat;$endLng,$endLat?alternatives=true&overview=full&geometries=geojson"

        return@withContext try {
            val req = Request.Builder().url(url).get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val routes = JSONObject(resp.body?.string() ?: "").getJSONArray("routes")
                val scored = mutableListOf<RouteOption>()
                for (i in 0 until routes.length()) {
                    val r = routes.getJSONObject(i)
                    val coords = r.getJSONObject("geometry").getJSONArray("coordinates")
                    val (count, penalty) = scorePolyline(coords, hazards)
                    scored.add(
                        RouteOption(
                            name = if (i == 0) "Fastest Route" else "Alternative Route $i",
                            distanceKm = r.getDouble("distance") / 1000.0,
                            durationMin = (r.getDouble("duration") / 60.0).toInt().coerceAtLeast(1),
                            hazardCount = count,
                            roughnessScore = penalty
                        )
                    )
                }
                val bestIdx = scored.indices.minByOrNull { scored[it].roughnessScore } ?: 0
                scored.mapIndexed { idx, opt -> opt.copy(isRecommendedSmoothest = idx == bestIdx) }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun scorePolyline(coords: JSONArray, hazards: List<RoadHazardEntity>): Pair<Int, Double> {
        var hits = 0
        var penalty = 0.0
        for (h in hazards) {
            for (i in 0 until coords.length() step 3) {
                val pt = coords.getJSONArray(i)
                val d = PotholeRadarEngine.distanceMeters(pt.getDouble(1), pt.getDouble(0), h.latitude, h.longitude)
                if (d <= 35.0) {
                    hits++
                    penalty += h.peakG * h.hitCount
                    break
                }
            }
        }
        return Pair(hits, penalty)
    }
}
