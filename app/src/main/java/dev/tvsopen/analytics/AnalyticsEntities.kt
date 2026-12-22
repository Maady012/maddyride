package dev.tvsopen.analytics

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToLong

data class RefillEntity(
    val id: Long = 0,
    val timestamp: Long,
    val odometerKm: Float,
    val liters: Float,
    val costInr: Float,
    val pricePerLiter: Float,
    val preFillBars: Int,
    val postFillBars: Int,
    val preFillPct: Float,
    val postFillPct: Float,
    val isFullTank: Boolean,
    val isAutoDetected: Boolean,
    val isConfirmed: Boolean,
    val notes: String = ""
)

data class RideSessionEntity(
    val id: Long = 0,
    val dateEpochDay: Long,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val durationSec: Int,
    val movingSec: Int,
    val idleSec: Int,
    val isgActiveSec: Int,
    val distanceKm: Float,
    val startOdometerKm: Float,
    val endOdometerKm: Float,
    val topSpeedKmh: Int,
    val avgSpeedKmh: Float,
    val ecoPct: Float,
    val cruisePct: Float,
    val powerPct: Float,
    val harshBrakeCount: Int,
    val smoothAccelPct: Float,
    val ecoScore: Int,
    val estimatedFuelLiters: Float,
    val estimatedCostInr: Float,
    val startBatteryV: Float? = null,
    val endBatteryV: Float? = null,
    val peakEngineTempStatus: String = "—",
    val startFuelBars: Int? = null,
    val endFuelBars: Int? = null,
    val peakEngineTempC: Int? = null,
    val maxEngineRpm: Int? = null,
    val avgThrottlePct: Float? = null,
    val timeTo60Sec: Float? = null,
    val tripFMeters: Int? = null,
    val clusterAvgKmpl: Int? = null,
    val clusterDteKm: Int? = null,
    val serviceDue: Boolean = false,
    val milOn: Boolean = false,
    val milBlinkCode: Int? = null,
    val sideStandTriggered: Boolean = false,
)

data class RideWaypointEntity(
    val id: Long = 0,
    val rideId: Long,
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val speedKmh: Float,
    val isHarshBrake: Boolean = false,
    val isIsgStopped: Boolean = false
)

data class RideWithWaypoints(
    val ride: RideSessionEntity,
    val waypoints: List<RideWaypointEntity>
)

/** Identity used by cloud merge: fill time + odometer (0.1 km). */
internal fun RefillEntity.syncKey(): String =
    "$timestamp:${(odometerKm * 10f).roundToLong()}"

class AnalyticsDao(private val helper: AnalyticsDatabase) {
    private val refillsFlow = MutableStateFlow<List<RefillEntity>>(emptyList())
    private val ridesFlow = MutableStateFlow<List<RideSessionEntity>>(emptyList())
    private val waypointsTick = MutableStateFlow(0L)
    private val mutationListeners = CopyOnWriteArrayList<() -> Unit>()

    fun addMutationListener(listener: () -> Unit) {
        mutationListeners.add(listener)
    }

    private fun notifyMutated() {
        mutationListeners.forEach { it() }
    }

    init {
        refresh()
    }

    private fun refresh() {
        refillsFlow.value = queryRefills()
        ridesFlow.value = queryRides()
        waypointsTick.value = System.currentTimeMillis()
    }

    fun observeLast6Refills(): Flow<List<RefillEntity>> = refillsFlow.map { it.take(6) }
    fun observeAllRefills(): Flow<List<RefillEntity>> = refillsFlow
    fun observeUnconfirmedRefills(): Flow<List<RefillEntity>> = refillsFlow.map { list -> list.filter { !it.isConfirmed && it.isAutoDetected } }
    fun observeMonthRefills(monthStartMs: Long): Flow<List<RefillEntity>> = refillsFlow.map { list -> list.filter { it.timestamp >= monthStartMs } }
    fun observeRidesSince(startEpochDay: Long): Flow<List<RideSessionEntity>> = ridesFlow.map { list -> list.filter { it.dateEpochDay >= startEpochDay }.sortedBy { it.dateEpochDay } }
    fun observeAllRides(): Flow<List<RideSessionEntity>> = ridesFlow
    /**
     * True calendar-day average over the last 30 days (km ÷ 30), not km per
     * riding day — dividing by only the days ridden overstated daily use and
     * made service due sooner than it really is.
     */
    fun observeAvgDailyKm30d(thirtyDaysAgoEpoch: Long): Flow<Float> = ridesFlow.map { list ->
        val recent = list.filter { it.dateEpochDay >= thirtyDaysAgoEpoch }
        recent.sumOf { it.distanceKm.toDouble() }.toFloat() / 30f
    }

    fun observeRideWithWaypoints(rideId: Long): Flow<RideWithWaypoints?> =
        waypointsTick.map {
            val ride = ridesFlow.value.firstOrNull { it.id == rideId } ?: return@map null
            RideWithWaypoints(ride, queryWaypoints(rideId))
        }

    fun observeWaypointsForRide(rideId: Long): Flow<List<RideWaypointEntity>> =
        waypointsTick.map { queryWaypoints(rideId) }

    suspend fun insertRefill(refill: RefillEntity): Long {
        val id = helper.writableDatabase.insert("refills", null, refill.toCv())
        refresh()
        notifyMutated()
        return id
    }

    /**
     * Updates a fill-up. When the edit moves its timestamp or odometer, the
     * old cloud-merge identity is tombstoned so a later sync does not pull
     * the old copy back as a second fill-up.
     */
    suspend fun updateRefill(previous: RefillEntity?, refill: RefillEntity) {
        helper.writableDatabase.update("refills", refill.toCv(), "id=?", arrayOf(refill.id.toString()))
        if (previous != null && previous.syncKey() != refill.syncKey()) {
            helper.markRefillTombstone(previous)
        }
        refresh()
        notifyMutated()
    }

    /** Deletes a fill-up and tombstones its cloud identity so sync cannot restore it. */
    suspend fun deleteRefill(refill: RefillEntity) {
        helper.writableDatabase.delete("refills", "id=?", arrayOf(refill.id.toString()))
        helper.markRefillTombstone(refill)
        refresh()
        notifyMutated()
    }

    fun isRefillTombstoned(refill: RefillEntity): Boolean =
        helper.refillTombstones().contains(refill.syncKey())

    suspend fun insertRideSession(session: RideSessionEntity): Long {
        val id = helper.writableDatabase.insert("ride_sessions", null, session.toCv())
        refresh()
        notifyMutated()
        return id
    }

    suspend fun insertWaypoint(wp: RideWaypointEntity): Long {
        val id = helper.writableDatabase.insert("ride_waypoints", null, wp.toCv())
        waypointsTick.value = System.currentTimeMillis()
        notifyMutated()
        return id
    }

    suspend fun clearAll() {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("ride_waypoints", null, null)
            db.delete("ride_sessions", null, null)
            db.delete("refills", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        refresh()
    }

    /** Removes ghost micro-rides saved before the micro-ride guard existed. */
    suspend fun deleteGhostRides(): Int {
        val db = helper.writableDatabase
        var removed = 0
        db.beginTransaction()
        try {
            val ids = mutableListOf<Long>()
            db.rawQuery("SELECT id FROM ride_sessions WHERE distanceKm < 0.2 OR movingSec < 30", null).use { c ->
                while (c.moveToNext()) ids.add(c.getLong(0))
            }
            for (id in ids) {
                db.delete("ride_waypoints", "rideId=?", arrayOf(id.toString()))
                removed += db.delete("ride_sessions", "id=?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (removed > 0) refresh()
        return removed
    }

    suspend fun getAllRefillsOnce(): List<RefillEntity> = queryRefills()
    suspend fun getAllRidesOnce(): List<RideSessionEntity> = queryRides()
    fun getWaypointsForRideOnce(rideId: Long): List<RideWaypointEntity> = queryWaypoints(rideId)

    suspend fun getAllWaypointsWithRideStartOnce(): List<SnapshotWaypoint> {
        val ridesById = queryRides().associateBy { it.id }
        val out = mutableListOf<SnapshotWaypoint>()
        helper.readableDatabase.rawQuery("SELECT * FROM ride_waypoints ORDER BY timestampMs ASC", null).use { c ->
            while (c.moveToNext()) {
                val rideId = c.getLong(c.getColumnIndexOrThrow("rideId"))
                val rideStart = ridesById[rideId]?.startTimeMs ?: continue
                out.add(
                    SnapshotWaypoint(
                        rideStartTimeMs = rideStart,
                        timestampMs = c.getLong(c.getColumnIndexOrThrow("timestampMs")),
                        latitude = c.getDouble(c.getColumnIndexOrThrow("latitude")),
                        longitude = c.getDouble(c.getColumnIndexOrThrow("longitude")),
                        speedKmh = c.getFloat(c.getColumnIndexOrThrow("speedKmh")),
                        isHarshBrake = c.getInt(c.getColumnIndexOrThrow("isHarshBrake")) != 0,
                        isIsgStopped = c.getInt(c.getColumnIndexOrThrow("isIsgStopped")) != 0,
                    )
                )
            }
        }
        return out
    }

    suspend fun applyMergedData(
        mergedRefills: List<RefillEntity>,
        mergedRides: List<RideSessionEntity>,
        mergedWaypoints: List<SnapshotWaypoint>,
    ) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val existingRefills = queryRefills().associateBy { it.timestamp to (it.odometerKm * 10f).roundToLong() }
            for (r in mergedRefills) {
                val key = r.timestamp to (r.odometerKm * 10f).roundToLong()
                val cur = existingRefills[key]
                if (cur == null) {
                    db.insert("refills", null, r.toCv())
                } else if (!cur.isConfirmed && r.isConfirmed) {
                    db.update("refills", r.toCv(), "id=?", arrayOf(cur.id.toString()))
                }
            }

            val existingRides = queryRides().associateBy { it.startTimeMs }.toMutableMap()
            val rideIdByStart = existingRides.mapValues { it.value.id }.toMutableMap()
            for (s in mergedRides) {
                val cur = existingRides[s.startTimeMs]
                if (cur == null) {
                    val newId = db.insert("ride_sessions", null, s.toCv())
                    if (newId > 0) rideIdByStart[s.startTimeMs] = newId
                } else if (s.durationSec > cur.durationSec || s.endTimeMs > cur.endTimeMs) {
                    db.update("ride_sessions", s.toCv(), "id=?", arrayOf(cur.id.toString()))
                }
            }

            val existingWpKeys = hashSetOf<Pair<Long, Long>>()
            val startByRideId = rideIdByStart.entries.associate { (start, id) -> id to start }
            db.rawQuery("SELECT rideId, timestampMs FROM ride_waypoints", null).use { c ->
                while (c.moveToNext()) {
                    val rid = c.getLong(0)
                    val ts = c.getLong(1)
                    val start = startByRideId[rid] ?: continue
                    existingWpKeys.add(start to ts)
                }
            }
            for (w in mergedWaypoints) {
                val rid = rideIdByStart[w.rideStartTimeMs] ?: continue
                val key = w.rideStartTimeMs to w.timestampMs
                if (existingWpKeys.add(key)) {
                    db.insert(
                        "ride_waypoints",
                        null,
                        RideWaypointEntity(
                            rideId = rid,
                            timestampMs = w.timestampMs,
                            latitude = w.latitude,
                            longitude = w.longitude,
                            speedKmh = w.speedKmh,
                            isHarshBrake = w.isHarshBrake,
                            isIsgStopped = w.isIsgStopped,
                        ).toCv(),
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        refresh()
    }

    private fun queryRefills(): List<RefillEntity> {
        val out = mutableListOf<RefillEntity>()
        helper.readableDatabase.rawQuery("SELECT * FROM refills ORDER BY timestamp DESC", null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    RefillEntity(
                        id = c.getLong(0), timestamp = c.getLong(1), odometerKm = c.getFloat(2),
                        liters = c.getFloat(3), costInr = c.getFloat(4), pricePerLiter = c.getFloat(5),
                        preFillBars = c.getInt(6), postFillBars = c.getInt(7), preFillPct = c.getFloat(8),
                        postFillPct = c.getFloat(9), isFullTank = c.getInt(10) == 1,
                        isAutoDetected = c.getInt(11) == 1, isConfirmed = c.getInt(12) == 1,
                        notes = c.getString(13) ?: ""
                    )
                )
            }
        }
        return out
    }

    private fun queryRides(): List<RideSessionEntity> {
        val out = mutableListOf<RideSessionEntity>()
        helper.readableDatabase.rawQuery("SELECT * FROM ride_sessions ORDER BY startTimeMs DESC", null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    RideSessionEntity(
                        id = c.getLong(0), dateEpochDay = c.getLong(1), startTimeMs = c.getLong(2),
                        endTimeMs = c.getLong(3), durationSec = c.getInt(4), movingSec = c.getInt(5),
                        idleSec = c.getInt(6), isgActiveSec = c.getInt(7), distanceKm = c.getFloat(8),
                        startOdometerKm = c.getFloat(9), endOdometerKm = c.getFloat(10),
                        topSpeedKmh = c.getInt(11), avgSpeedKmh = c.getFloat(12),
                        ecoPct = c.getFloat(13), cruisePct = c.getFloat(14), powerPct = c.getFloat(15),
                        harshBrakeCount = c.getInt(16), smoothAccelPct = c.getFloat(17), ecoScore = c.getInt(18),
                        estimatedFuelLiters = c.getFloat(19), estimatedCostInr = c.getFloat(20),
                        startBatteryV = if (c.isNull(21)) null else c.getFloat(21),
                        endBatteryV = if (c.isNull(22)) null else c.getFloat(22),
                        peakEngineTempStatus = c.getString(23) ?: "—",
                        startFuelBars = c.getColumnIndex("startFuelBars").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) },
                        endFuelBars = c.getColumnIndex("endFuelBars").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) },
                        peakEngineTempC = c.getColumnIndex("peakEngineTempC").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) },
                        maxEngineRpm = c.getColumnIndex("maxEngineRpm").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) },
                        avgThrottlePct = c.getColumnIndex("avgThrottlePct").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getFloat(it) },
                        timeTo60Sec = c.getColumnIndex("timeTo60Sec").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getFloat(it) },
                        tripFMeters = c.getColumnIndex("tripFMeters").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) },
                        clusterAvgKmpl = c.getColumnIndex("clusterAvgKmpl").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) },
                        clusterDteKm = c.getColumnIndex("clusterDteKm").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) },
                        serviceDue = c.getColumnIndex("serviceDue").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) != 0 } ?: false,
                        milOn = c.getColumnIndex("milOn").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) != 0 } ?: false,
                        milBlinkCode = c.getColumnIndex("milBlinkCode").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) },
                        sideStandTriggered = c.getColumnIndex("sideStandTriggered").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) != 0 } ?: false,
                    )
                )
            }
        }
        return out
    }

    private fun queryWaypoints(rideId: Long): List<RideWaypointEntity> {
        val out = mutableListOf<RideWaypointEntity>()
        helper.readableDatabase.rawQuery(
            "SELECT * FROM ride_waypoints WHERE rideId=? ORDER BY timestampMs ASC",
            arrayOf(rideId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    RideWaypointEntity(
                        id = c.getLong(0), rideId = c.getLong(1), timestampMs = c.getLong(2),
                        latitude = c.getDouble(3), longitude = c.getDouble(4), speedKmh = c.getFloat(5),
                        isHarshBrake = c.getInt(6) == 1, isIsgStopped = c.getInt(7) == 1
                    )
                )
            }
        }
        return out
    }

    private fun RefillEntity.toCv() = ContentValues().apply {
        put("timestamp", timestamp); put("odometerKm", odometerKm); put("liters", liters)
        put("costInr", costInr); put("pricePerLiter", pricePerLiter); put("preFillBars", preFillBars)
        put("postFillBars", postFillBars); put("preFillPct", preFillPct); put("postFillPct", postFillPct)
        put("isFullTank", if (isFullTank) 1 else 0); put("isAutoDetected", if (isAutoDetected) 1 else 0)
        put("isConfirmed", if (isConfirmed) 1 else 0); put("notes", notes)
    }

    private fun RideSessionEntity.toCv() = ContentValues().apply {
        put("dateEpochDay", dateEpochDay); put("startTimeMs", startTimeMs); put("endTimeMs", endTimeMs)
        put("durationSec", durationSec); put("movingSec", movingSec); put("idleSec", idleSec)
        put("isgActiveSec", isgActiveSec); put("distanceKm", distanceKm)
        put("startOdometerKm", startOdometerKm); put("endOdometerKm", endOdometerKm)
        put("topSpeedKmh", topSpeedKmh); put("avgSpeedKmh", avgSpeedKmh)
        put("ecoPct", ecoPct); put("cruisePct", cruisePct); put("powerPct", powerPct)
        put("harshBrakeCount", harshBrakeCount); put("smoothAccelPct", smoothAccelPct); put("ecoScore", ecoScore)
        put("estimatedFuelLiters", estimatedFuelLiters); put("estimatedCostInr", estimatedCostInr)
        if (startBatteryV != null) put("startBatteryV", startBatteryV) else putNull("startBatteryV")
        if (endBatteryV != null) put("endBatteryV", endBatteryV) else putNull("endBatteryV")
        put("peakEngineTempStatus", peakEngineTempStatus)
        if (startFuelBars != null) put("startFuelBars", startFuelBars) else putNull("startFuelBars")
        if (endFuelBars != null) put("endFuelBars", endFuelBars) else putNull("endFuelBars")
        if (peakEngineTempC != null) put("peakEngineTempC", peakEngineTempC) else putNull("peakEngineTempC")
        if (maxEngineRpm != null) put("maxEngineRpm", maxEngineRpm) else putNull("maxEngineRpm")
        if (avgThrottlePct != null) put("avgThrottlePct", avgThrottlePct) else putNull("avgThrottlePct")
        if (timeTo60Sec != null) put("timeTo60Sec", timeTo60Sec) else putNull("timeTo60Sec")
        if (tripFMeters != null) put("tripFMeters", tripFMeters) else putNull("tripFMeters")
        if (clusterAvgKmpl != null) put("clusterAvgKmpl", clusterAvgKmpl) else putNull("clusterAvgKmpl")
        if (clusterDteKm != null) put("clusterDteKm", clusterDteKm) else putNull("clusterDteKm")
        put("serviceDue", if (serviceDue) 1 else 0)
        put("milOn", if (milOn) 1 else 0)
        if (milBlinkCode != null) put("milBlinkCode", milBlinkCode) else putNull("milBlinkCode")
        put("sideStandTriggered", if (sideStandTriggered) 1 else 0)
    }

    private fun RideWaypointEntity.toCv() = ContentValues().apply {
        put("rideId", rideId); put("timestampMs", timestampMs)
        put("latitude", latitude); put("longitude", longitude); put("speedKmh", speedKmh)
        put("isHarshBrake", if (isHarshBrake) 1 else 0); put("isIsgStopped", if (isIsgStopped) 1 else 0)
    }
}

class AnalyticsDatabase(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "jupiter_analytics.db", null, 2) {
    private val tombstonePrefs =
        ctx.applicationContext.getSharedPreferences("tvsride_refill_tombstones", Context.MODE_PRIVATE)

    fun markRefillTombstone(refill: RefillEntity) {
        val cur = refillTombstones()
        cur.add(refill.syncKey())
        tombstonePrefs.edit().putStringSet("keys", cur).apply()
    }

    fun refillTombstones(): MutableSet<String> =
        HashSet(tombstonePrefs.getStringSet("keys", emptySet()) ?: emptySet())

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        ensureSchema(db)
    }

    /**
     * Additive migrations only.
     *
     * The previous implementation dropped every table and recreated it, which
     * erased all rides, fill-ups and waypoints on any schema bump. Instead we
     * create what is missing and add missing columns in place, so rider data
     * always survives an app update.
     */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        ensureSchema(db)
    }

    private fun ensureSchema(db: SQLiteDatabase) {
        ensureTable(db, "refills", refillColumns)
        ensureTable(db, "ride_sessions", rideColumns)
        ensureTable(
            db,
            "ride_waypoints",
            waypointColumns,
            extra = "FOREIGN KEY(rideId) REFERENCES ride_sessions(id) ON DELETE CASCADE",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_waypoints_rideId ON ride_waypoints(rideId)")
    }

    private fun ensureTable(
        db: SQLiteDatabase,
        name: String,
        columns: List<Pair<String, String>>,
        extra: String? = null,
    ) {
        val existing = mutableSetOf<String>()
        db.rawQuery("PRAGMA table_info($name)", null).use { c ->
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) existing.add(c.getString(nameIdx))
        }
        if (existing.isEmpty()) {
            val defs = columns.joinToString(", ") { (col, type) -> "$col $type" }
            val tail = if (extra != null) ", $extra" else ""
            db.execSQL("CREATE TABLE $name ($defs$tail)")
            return
        }
        for ((col, type) in columns) {
            if (col in existing) continue
            // SQLite cannot ALTER-ADD a PRIMARY KEY or a NOT NULL column
            // without a default; existing rows keep their values.
            val decl = type
                .replace(" PRIMARY KEY AUTOINCREMENT", "")
                .replace(" NOT NULL", "")
            db.execSQL("ALTER TABLE $name ADD COLUMN $col $decl")
        }
    }

    private val refillColumns: List<Pair<String, String>> = listOf(
        "id" to "INTEGER PRIMARY KEY AUTOINCREMENT",
        "timestamp" to "INTEGER",
        "odometerKm" to "REAL",
        "liters" to "REAL",
        "costInr" to "REAL",
        "pricePerLiter" to "REAL",
        "preFillBars" to "INTEGER",
        "postFillBars" to "INTEGER",
        "preFillPct" to "REAL",
        "postFillPct" to "REAL",
        "isFullTank" to "INTEGER",
        "isAutoDetected" to "INTEGER DEFAULT 0",
        "isConfirmed" to "INTEGER DEFAULT 0",
        "notes" to "TEXT",
    )

    private val rideColumns: List<Pair<String, String>> = listOf(
        "id" to "INTEGER PRIMARY KEY AUTOINCREMENT",
        "dateEpochDay" to "INTEGER",
        "startTimeMs" to "INTEGER",
        "endTimeMs" to "INTEGER",
        "durationSec" to "INTEGER",
        "movingSec" to "INTEGER",
        "idleSec" to "INTEGER",
        "isgActiveSec" to "INTEGER",
        "distanceKm" to "REAL",
        "startOdometerKm" to "REAL",
        "endOdometerKm" to "REAL",
        "topSpeedKmh" to "INTEGER",
        "avgSpeedKmh" to "REAL",
        "ecoPct" to "REAL",
        "cruisePct" to "REAL",
        "powerPct" to "REAL",
        "harshBrakeCount" to "INTEGER",
        "smoothAccelPct" to "REAL",
        "ecoScore" to "INTEGER",
        "estimatedFuelLiters" to "REAL",
        "estimatedCostInr" to "REAL",
        "startBatteryV" to "REAL",
        "endBatteryV" to "REAL",
        "peakEngineTempStatus" to "TEXT",
        "startFuelBars" to "INTEGER",
        "endFuelBars" to "INTEGER",
        "peakEngineTempC" to "INTEGER",
        "maxEngineRpm" to "INTEGER",
        "avgThrottlePct" to "REAL",
        "timeTo60Sec" to "REAL",
        "tripFMeters" to "INTEGER",
        "clusterAvgKmpl" to "INTEGER",
        "clusterDteKm" to "INTEGER",
        "serviceDue" to "INTEGER DEFAULT 0",
        "milOn" to "INTEGER DEFAULT 0",
        "milBlinkCode" to "INTEGER",
        "sideStandTriggered" to "INTEGER DEFAULT 0",
    )

    private val waypointColumns: List<Pair<String, String>> = listOf(
        "id" to "INTEGER PRIMARY KEY AUTOINCREMENT",
        "rideId" to "INTEGER NOT NULL",
        "timestampMs" to "INTEGER",
        "latitude" to "REAL",
        "longitude" to "REAL",
        "speedKmh" to "REAL",
        "isHarshBrake" to "INTEGER",
        "isIsgStopped" to "INTEGER",
    )

    private val daoInstance by lazy { AnalyticsDao(this) }
    fun dao(): AnalyticsDao = daoInstance

    companion object {
        @Volatile private var INSTANCE: AnalyticsDatabase? = null
        fun get(ctx: Context): AnalyticsDatabase =
            INSTANCE ?: synchronized(this) { INSTANCE ?: AnalyticsDatabase(ctx).also { INSTANCE = it } }
    }
}
