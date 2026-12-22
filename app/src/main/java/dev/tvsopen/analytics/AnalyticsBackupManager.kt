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
                put("version", 3)
                put("vehicle", "TVS Jupiter 125 DT SXC")
                put("exportedAt", System.currentTimeMillis())
                put("refills", JSONArray().apply {
                    refills.forEach { put(refillJson(it)) }
                })
                put("rideSessions", JSONArray().apply {
                    rides.forEach { s ->
                        put(rideJson(s).put("waypoints", JSONArray().apply {
                            dao.getWaypointsForRideOnce(s.id).forEach { put(waypointJson(it)) }
                        }))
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
                            isAutoDetected = o.optBoolean("isAutoDetected", false),
                            isConfirmed = o.optBoolean("isConfirmed", false),
                            notes = o.optString("notes", "")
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
                    val rideId = dao.insertRideSession(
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
                            estimatedCostInr = o.optDouble("estimatedCostInr", 0.0).toFloat(),
                            startBatteryV = o.floatOrNull("startBatteryV"),
                            endBatteryV = o.floatOrNull("endBatteryV"),
                            peakEngineTempStatus = o.optString("peakEngineTempStatus", "—"),
                            startFuelBars = o.intOrNull("startFuelBars"),
                            endFuelBars = o.intOrNull("endFuelBars"),
                            peakEngineTempC = o.intOrNull("peakEngineTempC"),
                            maxEngineRpm = o.intOrNull("maxEngineRpm"),
                            avgThrottlePct = o.floatOrNull("avgThrottlePct"),
                            timeTo60Sec = o.floatOrNull("timeTo60Sec"),
                            tripFMeters = o.intOrNull("tripFMeters"),
                            clusterAvgKmpl = o.intOrNull("clusterAvgKmpl"),
                            clusterDteKm = o.intOrNull("clusterDteKm"),
                            serviceDue = o.optBoolean("serviceDue", false),
                            milOn = o.optBoolean("milOn", false),
                            milBlinkCode = o.intOrNull("milBlinkCode"),
                            sideStandTriggered = o.optBoolean("sideStandTriggered", false)
                        )
                    )
                    count++
                    // Routes belong to the ride; re-link them to the new row id.
                    o.optJSONArray("waypoints")?.let { wps ->
                        for (j in 0 until wps.length()) {
                            val w = wps.getJSONObject(j)
                            dao.insertWaypoint(
                                RideWaypointEntity(
                                    rideId = rideId,
                                    timestampMs = w.optLong("timestampMs", 0L),
                                    latitude = w.optDouble("latitude", 0.0),
                                    longitude = w.optDouble("longitude", 0.0),
                                    speedKmh = w.optDouble("speedKmh", 0.0).toFloat(),
                                    isHarshBrake = w.optBoolean("isHarshBrake", false),
                                    isIsgStopped = w.optBoolean("isIsgStopped", false)
                                )
                            )
                            count++
                        }
                    }
                }
            }
            setSyncStatus(ctx, "Cloud Synced")
            count
        } catch (_: Exception) {
            0
        }
    }

    private fun refillJson(r: RefillEntity): JSONObject = JSONObject().apply {
        put("timestamp", r.timestamp)
        put("odometerKm", r.odometerKm)
        put("liters", r.liters)
        put("costInr", r.costInr)
        put("pricePerLiter", r.pricePerLiter)
        put("preFillBars", r.preFillBars)
        put("postFillBars", r.postFillBars)
        put("preFillPct", r.preFillPct)
        put("postFillPct", r.postFillPct)
        put("isFullTank", r.isFullTank)
        put("isAutoDetected", r.isAutoDetected)
        put("isConfirmed", r.isConfirmed)
        put("notes", r.notes)
    }

    private fun rideJson(s: RideSessionEntity): JSONObject = JSONObject().apply {
        put("dateEpochDay", s.dateEpochDay)
        put("startTimeMs", s.startTimeMs)
        put("endTimeMs", s.endTimeMs)
        put("durationSec", s.durationSec)
        put("movingSec", s.movingSec)
        put("idleSec", s.idleSec)
        put("isgActiveSec", s.isgActiveSec)
        put("distanceKm", s.distanceKm)
        put("startOdometerKm", s.startOdometerKm)
        put("endOdometerKm", s.endOdometerKm)
        put("topSpeedKmh", s.topSpeedKmh)
        put("avgSpeedKmh", s.avgSpeedKmh)
        put("ecoPct", s.ecoPct)
        put("cruisePct", s.cruisePct)
        put("powerPct", s.powerPct)
        put("harshBrakeCount", s.harshBrakeCount)
        put("smoothAccelPct", s.smoothAccelPct)
        put("ecoScore", s.ecoScore)
        put("estimatedFuelLiters", s.estimatedFuelLiters)
        put("estimatedCostInr", s.estimatedCostInr)
        put("startBatteryV", s.startBatteryV ?: JSONObject.NULL)
        put("endBatteryV", s.endBatteryV ?: JSONObject.NULL)
        put("peakEngineTempStatus", s.peakEngineTempStatus)
        put("startFuelBars", s.startFuelBars ?: JSONObject.NULL)
        put("endFuelBars", s.endFuelBars ?: JSONObject.NULL)
        put("peakEngineTempC", s.peakEngineTempC ?: JSONObject.NULL)
        put("maxEngineRpm", s.maxEngineRpm ?: JSONObject.NULL)
        put("avgThrottlePct", s.avgThrottlePct ?: JSONObject.NULL)
        put("timeTo60Sec", s.timeTo60Sec ?: JSONObject.NULL)
        put("tripFMeters", s.tripFMeters ?: JSONObject.NULL)
        put("clusterAvgKmpl", s.clusterAvgKmpl ?: JSONObject.NULL)
        put("clusterDteKm", s.clusterDteKm ?: JSONObject.NULL)
        put("serviceDue", s.serviceDue)
        put("milOn", s.milOn)
        put("milBlinkCode", s.milBlinkCode ?: JSONObject.NULL)
        put("sideStandTriggered", s.sideStandTriggered)
    }

    private fun waypointJson(w: RideWaypointEntity): JSONObject = JSONObject().apply {
        put("timestampMs", w.timestampMs)
        put("latitude", w.latitude)
        put("longitude", w.longitude)
        put("speedKmh", w.speedKmh)
        put("isHarshBrake", w.isHarshBrake)
        put("isIsgStopped", w.isIsgStopped)
    }

    /** Missing or JSON null -> null, so older backups keep working. */
    private fun JSONObject.floatOrNull(key: String): Float? =
        if (isNull(key)) null else optDouble(key).toFloat()

    private fun JSONObject.intOrNull(key: String): Int? =
        if (isNull(key)) null else optInt(key)
}
