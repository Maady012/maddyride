package dev.tvsopen.analytics

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object AnalyticsBackupManager {
    private const val PREFS = "analytics_backup_prefs"
    private const val KEY_SYNC_STATUS = "cloud_sync_status"

    fun getSyncStatus(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SYNC_STATUS, "Cloud: Not synced") ?: "Cloud: Not synced"

    fun setSyncStatus(ctx: Context, status: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SYNC_STATUS, status).apply()
    }

    suspend fun exportToUri(ctx: Context, uri: Uri, dao: AnalyticsDao): Boolean = withContext(Dispatchers.IO) {
        try {
            val refills = dao.getAllRefillsOnce()
            val rides = dao.getAllRidesOnce()
            val root = JSONObject().apply {
                put("version", 2)
                put("vehicle", "TVS Jupiter 125 DT SXC")
                put("exportedAt", System.currentTimeMillis())
                put("refills", JSONArray().apply {
                    refills.forEach { r ->
                        put(JSONObject().apply {
                            put("timestamp", r.timestamp); put("odometerKm", r.odometerKm)
                            put("liters", r.liters); put("costInr", r.costInr)
                            put("pricePerLiter", r.pricePerLiter); put("preFillBars", r.preFillBars)
                            put("postFillBars", r.postFillBars); put("preFillPct", r.preFillPct)
                            put("postFillPct", r.postFillPct); put("isFullTank", r.isFullTank)
                            put("isAutoDetected", r.isAutoDetected); put("isConfirmed", r.isConfirmed)
                        })
                    }
                })
                put("rideSessions", JSONArray().apply {
                    rides.forEach { s ->
                        put(JSONObject().apply {
                            put("dateEpochDay", s.dateEpochDay); put("startTimeMs", s.startTimeMs)
                            put("endTimeMs", s.endTimeMs); put("durationSec", s.durationSec)
                            put("movingSec", s.movingSec); put("idleSec", s.idleSec)
                            put("isgActiveSec", s.isgActiveSec); put("distanceKm", s.distanceKm)
                            put("startOdometerKm", s.startOdometerKm); put("endOdometerKm", s.endOdometerKm)
                            put("topSpeedKmh", s.topSpeedKmh); put("avgSpeedKmh", s.avgSpeedKmh)
                            put("ecoPct", s.ecoPct); put("cruisePct", s.cruisePct)
                            put("powerPct", s.powerPct); put("harshBrakeCount", s.harshBrakeCount)
                            put("smoothAccelPct", s.smoothAccelPct); put("ecoScore", s.ecoScore)
                            put("estimatedFuelLiters", s.estimatedFuelLiters); put("estimatedCostInr", s.estimatedCostInr)
                        })
                    }
                })
            }
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(root.toString(2).toByteArray())
            } ?: return@withContext false
            setSyncStatus(ctx, "Cloud Synced")
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun importFromUri(ctx: Context, uri: Uri, dao: AnalyticsDao): Int = withContext(Dispatchers.IO) {
        try {
            val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: return@withContext 0
            val root = JSONObject(text)
            var count = 0
            root.optJSONArray("refills")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    dao.insertRefill(
                        RefillEntity(
                            timestamp = o.getLong("timestamp"),
                            odometerKm = o.getDouble("odometerKm").toFloat(),
                            liters = o.getDouble("liters").toFloat(),
                            costInr = o.getDouble("costInr").toFloat(),
                            pricePerLiter = o.getDouble("pricePerLiter").toFloat(),
                            preFillBars = o.getInt("preFillBars"),
                            postFillBars = o.getInt("postFillBars"),
                            preFillPct = o.getDouble("preFillPct").toFloat(),
                            postFillPct = o.getDouble("postFillPct").toFloat(),
                            isFullTank = o.getBoolean("isFullTank"),
                            isAutoDetected = o.getBoolean("isAutoDetected"),
                            isConfirmed = o.getBoolean("isConfirmed")
                        )
                    )
                    count++
                }
            }
            root.optJSONArray("rideSessions")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val startMs = o.optLong("startTimeMs", o.optLong("startTime", 0L))
                    val dur = o.getInt("durationSec")
                    dao.insertRideSession(
                        RideSessionEntity(
                            dateEpochDay = o.getLong("dateEpochDay"),
                            startTimeMs = startMs,
                            endTimeMs = o.optLong("endTimeMs", startMs + dur * 1000L),
                            durationSec = dur,
                            movingSec = o.optInt("movingSec", dur),
                            idleSec = o.optInt("idleSec", 0),
                            isgActiveSec = o.optInt("isgActiveSec", 0),
                            distanceKm = o.getDouble("distanceKm").toFloat(),
                            startOdometerKm = o.optDouble("startOdometerKm", 0.0).toFloat(),
                            endOdometerKm = o.optDouble("endOdometerKm", 0.0).toFloat(),
                            topSpeedKmh = o.getInt("topSpeedKmh"),
                            avgSpeedKmh = o.getDouble("avgSpeedKmh").toFloat(),
                            ecoPct = o.getDouble("ecoPct").toFloat(),
                            cruisePct = o.getDouble("cruisePct").toFloat(),
                            powerPct = o.getDouble("powerPct").toFloat(),
                            harshBrakeCount = o.getInt("harshBrakeCount"),
                            smoothAccelPct = o.getDouble("smoothAccelPct").toFloat(),
                            ecoScore = o.getInt("ecoScore"),
                            estimatedFuelLiters = o.optDouble("estimatedFuelLiters", 0.0).toFloat(),
                            estimatedCostInr = o.optDouble("estimatedCostInr", 0.0).toFloat()
                        )
                    )
                    count++
                }
            }
            setSyncStatus(ctx, "Cloud Synced")
            count
        } catch (_: Exception) {
            0
        }
    }
}
