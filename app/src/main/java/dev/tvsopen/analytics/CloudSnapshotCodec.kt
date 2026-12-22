package dev.tvsopen.analytics

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

data class PrefEntry(
    val type: String,
    val value: Any,
)

data class SnapshotWaypoint(
    val rideStartTimeMs: Long,
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val speedKmh: Float,
    val isHarshBrake: Boolean = false,
    val isIsgStopped: Boolean = false,
)

data class FullAppSnapshot(
    val version: Int = 3,
    val updatedAtMs: Long = 0L,
    val prefsUpdatedAtMs: Long = 0L,
    val refills: List<RefillEntity> = emptyList(),
    val rides: List<RideSessionEntity> = emptyList(),
    val waypoints: List<SnapshotWaypoint> = emptyList(),
    val prefs: Map<String, PrefEntry> = emptyMap(),
)

private fun JSONObject.optFloatOrNull(key: String): Float? =
    if (!has(key) || isNull(key)) null else optDouble(key).toFloat()

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (!has(key) || isNull(key)) null else optInt(key)

object CloudSnapshotCodec {

    fun toJson(snapshot: FullAppSnapshot): JSONObject = JSONObject().apply {
        put("version", snapshot.version)
        put("updatedAtMs", snapshot.updatedAtMs)
        put("prefsUpdatedAtMs", snapshot.prefsUpdatedAtMs)
        put("refills", JSONArray().apply {
            snapshot.refills.forEach { r ->
                put(JSONObject().apply {
                    put("timestamp", r.timestamp)
                    put("odometerKm", r.odometerKm.toDouble())
                    put("liters", r.liters.toDouble())
                    put("costInr", r.costInr.toDouble())
                    put("pricePerLiter", r.pricePerLiter.toDouble())
                    put("preFillBars", r.preFillBars)
                    put("postFillBars", r.postFillBars)
                    put("preFillPct", r.preFillPct.toDouble())
                    put("postFillPct", r.postFillPct.toDouble())
                    put("isFullTank", r.isFullTank)
                    put("isAutoDetected", r.isAutoDetected)
                    put("isConfirmed", r.isConfirmed)
                    put("notes", r.notes)
                })
            }
        })
        put("rideSessions", JSONArray().apply {
            snapshot.rides.forEach { s ->
                put(JSONObject().apply {
                    put("dateEpochDay", s.dateEpochDay)
                    put("startTimeMs", s.startTimeMs)
                    put("endTimeMs", s.endTimeMs)
                    put("durationSec", s.durationSec)
                    put("movingSec", s.movingSec)
                    put("idleSec", s.idleSec)
                    put("isgActiveSec", s.isgActiveSec)
                    put("distanceKm", s.distanceKm.toDouble())
                    put("startOdometerKm", s.startOdometerKm.toDouble())
                    put("endOdometerKm", s.endOdometerKm.toDouble())
                    put("topSpeedKmh", s.topSpeedKmh)
                    put("avgSpeedKmh", s.avgSpeedKmh.toDouble())
                    put("ecoPct", s.ecoPct.toDouble())
                    put("cruisePct", s.cruisePct.toDouble())
                    put("powerPct", s.powerPct.toDouble())
                    put("harshBrakeCount", s.harshBrakeCount)
                    put("smoothAccelPct", s.smoothAccelPct.toDouble())
                    put("ecoScore", s.ecoScore)
                    put("estimatedFuelLiters", s.estimatedFuelLiters.toDouble())
                    put("estimatedCostInr", s.estimatedCostInr.toDouble())
                    // Extra fields the tracker records; written as null when
                    // absent so older backups still decode.
                    put("startBatteryV", s.startBatteryV?.toDouble() ?: JSONObject.NULL)
                    put("endBatteryV", s.endBatteryV?.toDouble() ?: JSONObject.NULL)
                    put("peakEngineTempStatus", s.peakEngineTempStatus)
                    put("startFuelBars", s.startFuelBars ?: JSONObject.NULL)
                    put("endFuelBars", s.endFuelBars ?: JSONObject.NULL)
                    put("peakEngineTempC", s.peakEngineTempC ?: JSONObject.NULL)
                    put("maxEngineRpm", s.maxEngineRpm ?: JSONObject.NULL)
                    put("avgThrottlePct", s.avgThrottlePct?.toDouble() ?: JSONObject.NULL)
                    put("timeTo60Sec", s.timeTo60Sec?.toDouble() ?: JSONObject.NULL)
                    put("tripFMeters", s.tripFMeters ?: JSONObject.NULL)
                    put("clusterAvgKmpl", s.clusterAvgKmpl ?: JSONObject.NULL)
                    put("clusterDteKm", s.clusterDteKm ?: JSONObject.NULL)
                    put("serviceDue", s.serviceDue)
                    put("milOn", s.milOn)
                    put("milBlinkCode", s.milBlinkCode ?: JSONObject.NULL)
                    put("sideStandTriggered", s.sideStandTriggered)
                })
            }
        })
        put("waypoints", JSONArray().apply {
            snapshot.waypoints.forEach { w ->
                put(JSONObject().apply {
                    put("rideStartTimeMs", w.rideStartTimeMs)
                    put("timestampMs", w.timestampMs)
                    put("latitude", w.latitude)
                    put("longitude", w.longitude)
                    put("speedKmh", w.speedKmh.toDouble())
                    put("isHarshBrake", w.isHarshBrake)
                    put("isIsgStopped", w.isIsgStopped)
                })
            }
        })
        put("prefs", JSONObject().apply {
            snapshot.prefs.forEach { (key, entry) ->
                put(key, JSONObject().apply {
                    put("t", entry.type)
                    if (entry.type == "SS" && entry.value is Set<*>) {
                        put("v", JSONArray().apply {
                            entry.value.forEach { item -> put(item.toString()) }
                        })
                    } else {
                        put("v", entry.value)
                    }
                })
            }
        })
    }

    fun fromJson(json: JSONObject): FullAppSnapshot {
        val refills = mutableListOf<RefillEntity>()
        json.optJSONArray("refills")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                refills.add(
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
                        isConfirmed = o.getBoolean("isConfirmed"),
                        notes = o.optString("notes", ""),
                    )
                )
            }
        }

        val rides = mutableListOf<RideSessionEntity>()
        json.optJSONArray("rideSessions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val startMs = o.optLong("startTimeMs", o.optLong("startTime", 0L))
                val dur = o.getInt("durationSec")
                rides.add(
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
                        startBatteryV = o.optFloatOrNull("startBatteryV"),
                        endBatteryV = o.optFloatOrNull("endBatteryV"),
                        peakEngineTempStatus = o.optString("peakEngineTempStatus", "—"),
                        startFuelBars = o.optIntOrNull("startFuelBars"),
                        endFuelBars = o.optIntOrNull("endFuelBars"),
                        peakEngineTempC = o.optIntOrNull("peakEngineTempC"),
                        maxEngineRpm = o.optIntOrNull("maxEngineRpm"),
                        avgThrottlePct = o.optFloatOrNull("avgThrottlePct"),
                        timeTo60Sec = o.optFloatOrNull("timeTo60Sec"),
                        tripFMeters = o.optIntOrNull("tripFMeters"),
                        clusterAvgKmpl = o.optIntOrNull("clusterAvgKmpl"),
                        clusterDteKm = o.optIntOrNull("clusterDteKm"),
                        serviceDue = o.optBoolean("serviceDue", false),
                        milOn = o.optBoolean("milOn", false),
                        milBlinkCode = o.optIntOrNull("milBlinkCode"),
                        sideStandTriggered = o.optBoolean("sideStandTriggered", false),
                    )
                )
            }
        }

        val waypoints = mutableListOf<SnapshotWaypoint>()
        json.optJSONArray("waypoints")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                waypoints.add(
                    SnapshotWaypoint(
                        rideStartTimeMs = o.getLong("rideStartTimeMs"),
                        timestampMs = o.getLong("timestampMs"),
                        latitude = o.optDouble("latitude", o.optDouble("lat", 0.0)),
                        longitude = o.optDouble("longitude", o.optDouble("lon", 0.0)),
                        speedKmh = o.getDouble("speedKmh").toFloat(),
                        isHarshBrake = o.optBoolean("isHarshBrake", false),
                        isIsgStopped = o.optBoolean("isIsgStopped", false),
                    )
                )
            }
        }

        val prefs = mutableMapOf<String, PrefEntry>()
        json.optJSONObject("prefs")?.let { prefsObj ->
            val keys = prefsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val entryObj = prefsObj.optJSONObject(k) ?: continue
                val t = entryObj.optString("t", "")
                val value: Any? = when (t) {
                    "B" -> entryObj.optBoolean("v")
                    "I" -> entryObj.optInt("v")
                    "L" -> entryObj.optLong("v")
                    "F" -> entryObj.optDouble("v").toFloat()
                    "S" -> entryObj.optString("v")
                    "SS" -> {
                        val arr = entryObj.optJSONArray("v")
                        val set = linkedSetOf<String>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                set.add(arr.getString(i))
                            }
                        }
                        set
                    }
                    else -> null
                }
                if (value != null) {
                    prefs[k] = PrefEntry(t, value)
                }
            }
        }

        return FullAppSnapshot(
            version = json.optInt("version", 3),
            updatedAtMs = json.optLong("updatedAtMs", 0L),
            prefsUpdatedAtMs = json.optLong("prefsUpdatedAtMs", 0L),
            refills = refills,
            rides = rides,
            waypoints = waypoints,
            prefs = prefs,
        )
    }

    fun merge(
        local: FullAppSnapshot,
        remote: FullAppSnapshot,
        nowMs: Long = System.currentTimeMillis(),
    ): FullAppSnapshot {
        val refillMap = linkedMapOf<Pair<Long, Long>, RefillEntity>()
        for (r in remote.refills + local.refills) {
            val key = r.timestamp to (r.odometerKm * 10f).roundToLong()
            val existing = refillMap[key]
            if (existing == null || (!existing.isConfirmed && r.isConfirmed)) {
                refillMap[key] = r
            }
        }
        val mergedRefills = refillMap.values.sortedByDescending { it.timestamp }

        val rideMap = linkedMapOf<Long, RideSessionEntity>()
        for (s in remote.rides + local.rides) {
            // Ghost micro-rides are never synced or restored from the cloud.
            if (s.distanceKm < 0.2f || s.movingSec < 30) continue
            val existing = rideMap[s.startTimeMs]
            if (existing == null || s.durationSec > existing.durationSec || s.endTimeMs > existing.endTimeMs) {
                rideMap[s.startTimeMs] = s
            }
        }
        val mergedRides = rideMap.values.sortedByDescending { it.startTimeMs }

        val wpMap = linkedMapOf<Pair<Long, Long>, SnapshotWaypoint>()
        for (w in remote.waypoints + local.waypoints) {
            if (!rideMap.containsKey(w.rideStartTimeMs)) continue
            val key = w.rideStartTimeMs to w.timestampMs
            wpMap.putIfAbsent(key, w)
        }
        val mergedWaypoints = wpMap.values.sortedBy { it.timestampMs }

        val useRemotePrefs = remote.prefsUpdatedAtMs > local.prefsUpdatedAtMs
        val mergedPrefs = if (useRemotePrefs) remote.prefs else local.prefs
        val mergedPrefsAt = maxOf(local.prefsUpdatedAtMs, remote.prefsUpdatedAtMs)

        return FullAppSnapshot(
            version = 3,
            updatedAtMs = maxOf(local.updatedAtMs, remote.updatedAtMs, nowMs),
            prefsUpdatedAtMs = mergedPrefsAt,
            refills = mergedRefills,
            rides = mergedRides,
            waypoints = mergedWaypoints,
            prefs = mergedPrefs,
        )
    }
}
