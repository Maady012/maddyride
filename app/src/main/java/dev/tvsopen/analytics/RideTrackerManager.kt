package dev.tvsopen.analytics

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max

class RideTrackerManager(
    private val ctx: Context? = null,
    private val dao: AnalyticsDao? = null,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO)
) {
    companion object {
        const val START_SPEED_KMH = 3.0f
        const val ODO_START_DELTA_KM = 0.1f
        const val MAX_ODO_JUMP_KM = 2.0f
        const val MIN_RIDE_DISTANCE_KM = 0.2f
        const val MIN_RIDE_MOVING_SEC = 30
        const val MAX_GPS_ACCURACY_M = 25f
        const val GPS_MAX_FIX_AGE_MS = 120_000L
        const val GPS_SAMPLE_INTERVAL_MS = 3_000L
        const val GPS_MIN_DISPLACEMENT_M = 10.0f
        const val IDLE_FINALIZE_MS = 180_000L // 3 minutes
        const val DEFAULT_FUEL_PRICE_INR = 102.0f
    }

    var activeRideStartMs: Long? = null
        private set
    private var startOdoKm: Float = 0f
    private var lastOdoKm: Float = 0f
    private var lastSeenOdoKm: Float? = null
    private var gpsDistanceM: Double = 0.0
    private var lastSampleMs: Long = 0L
    private var lastGpsMs: Long = 0L
    private var lastGpsLoc: Pair<Double, Double>? = null
    private var zeroSpeedSinceMs: Long? = null
    private var movingMs: Long = 0L
    private var idleMs: Long = 0L
    @Volatile
    private var liveLocation: Location? = null
    private var gpsListener: LocationListener? = null

    private val sampler = BehaviorSampler()
    private var startBattV: Float? = null
    private var endBattV: Float? = null
    private var startFuel: Int? = null
    private var endFuel: Int? = null
    private var peakTempC: Int? = null
    private var maxRpm: Int? = null
    private var throttleSum: Long = 0L
    private var throttleCount: Int = 0
    private var bestTimeTo60: Float? = null
    private var maxTripFM: Int? = null
    private var lastClusterKmpl: Int? = null
    private var lastClusterDte: Int? = null
    private var seenServiceDue: Boolean = false
    private var seenMilOn: Boolean = false
    private var lastMilBlink: Int? = null
    private var seenSideStand: Boolean = false

    fun onClusterTelemetry(t: dev.tvsopen.session.Telemetry) {
        if (activeRideStartMs == null) return
        t.batteryVoltage?.let { bv ->
            val v = bv / 10f
            if (startBattV == null) startBattV = v
            endBattV = v
        }
        t.fuelBars?.let { fb ->
            if (startFuel == null) startFuel = fb
            endFuel = fb
        }
        t.engineTempC?.let { tc ->
            // Ignore 0°C — cluster sends 0 when engine is off/cold; real temps are 60–100°C+
            if (tc > 10) peakTempC = maxOf(peakTempC ?: tc, tc)
        }
        t.engineRpm?.let { rpm ->
            maxRpm = maxOf(maxRpm ?: rpm, rpm)
        }
        t.throttlePercent?.let { thr ->
            throttleSum += thr
            throttleCount++
        }
        t.timeTo60Sec?.let { t60 ->
            if (t60 > 0.0) bestTimeTo60 = t60.toFloat()
        }
        t.tripFMeters?.let { tf ->
            if (tf > 0) maxTripFM = maxOf(maxTripFM ?: tf, tf)
        }
        t.avgEconomyKmpl?.let { lastClusterKmpl = it }
        t.distanceToEmptyKm?.let { lastClusterDte = it }
        if (t.serviceDue == true) seenServiceDue = true
        if (t.milOn == true) seenMilOn = true
        t.milBlinkCode?.let { if (it > 0) lastMilBlink = it }
        if (t.sideStandDown == true) seenSideStand = true
    }
    private val pendingWaypoints = mutableListOf<RideWaypointEntity>()

    fun onTelemetryTick(
        isConnected: Boolean,
        speedKmh: Float,
        odometerKm: Float,
        isgActive: Boolean = false,
        avgMileageKmL: Float = 48.0f,
        nowMs: Long = System.currentTimeMillis(),
        overrideLocation: Pair<Double, Double>? = null
    ): RideSessionEntity? {
        if (!isConnected) {
            return finalizeRide(avgMileageKmL, nowMs)
        }

        // Odometer sanity: ignore negative resets and impossible single-tick jumps.
        val prevOdo = lastSeenOdoKm
        val rawDelta = if (prevOdo != null) odometerKm - prevOdo else 0f
        val odoAccepted = prevOdo == null || (rawDelta >= 0f && rawDelta <= MAX_ODO_JUMP_KM)
        val safeOdo = if (odoAccepted) odometerKm else (prevOdo ?: odometerKm)
        val odoIncreased = prevOdo != null && odoAccepted && rawDelta >= ODO_START_DELTA_KM
        lastSeenOdoKm = safeOdo

        if (activeRideStartMs == null) {
            if (speedKmh > START_SPEED_KMH || odoIncreased) {
                activeRideStartMs = nowMs
                startOdoKm = if (odoIncreased) safeOdo - rawDelta else safeOdo
                lastOdoKm = safeOdo
                lastSampleMs = nowMs
                zeroSpeedSinceMs = null
                movingMs = 0L
                idleMs = 0L
                gpsDistanceM = 0.0
                lastGpsLoc = null
                lastGpsMs = 0L
                startBattV = null; endBattV = null
                startFuel = null; endFuel = null
                peakTempC = null; maxRpm = null
                throttleSum = 0L; throttleCount = 0
                bestTimeTo60 = null; maxTripFM = null
                lastClusterKmpl = null; lastClusterDte = null
                seenServiceDue = false; seenMilOn = false
                lastMilBlink = null; seenSideStand = false
                pendingWaypoints.clear()
                sampler.reset()
                startGpsUpdates()
            } else {
                return null
            }
        }

        if (odoAccepted) lastOdoKm = max(lastOdoKm, safeOdo)
        val dtMs = (nowMs - lastSampleMs).coerceIn(0L, 10_000L)
        if (speedKmh > 1f) {
            movingMs += dtMs
            zeroSpeedSinceMs = null
        } else {
            idleMs += dtMs
            if (zeroSpeedSinceMs == null) zeroSpeedSinceMs = nowMs
        }
        lastSampleMs = nowMs

        val prevHarsh = sampler.snapshot().harshBrakeCount
        sampler.onTick(speedKmh, isgActive, nowMs)
        val isHarsh = sampler.snapshot().harshBrakeCount > prevHarsh

        if (nowMs - lastGpsMs >= GPS_SAMPLE_INTERVAL_MS || overrideLocation != null) {
            sampleLocation(speedKmh, isHarsh, isgActive && speedKmh < 1f, nowMs, overrideLocation)
        }

        val idleStart = zeroSpeedSinceMs
        if (idleStart != null && (nowMs - idleStart) >= IDLE_FINALIZE_MS) {
            return finalizeRide(avgMileageKmL, nowMs)
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun sampleLocation(
        speedKmh: Float,
        isHarsh: Boolean,
        isIsgStopped: Boolean,
        nowMs: Long,
        overrideLocation: Pair<Double, Double>? = null,
    ) {
        val latLon: Pair<Double, Double> = if (overrideLocation != null) {
            overrideLocation
        } else {
            val c = ctx ?: return
            val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            val loc: Location? = liveLocation?.takeIf { isGoodFix(it, nowMs) }
                ?: try {
                    listOfNotNull(
                        lm.getLastKnownLocation(LocationManager.GPS_PROVIDER),
                        lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER),
                    ).filter { isGoodFix(it, nowMs) }.maxByOrNull { it.time }
                } catch (_: SecurityException) {
                    null
                }
            if (loc == null) return
            loc.latitude to loc.longitude
        }
        val prev = lastGpsLoc
        if (prev != null && overrideLocation == null) {
            val res = FloatArray(1)
            Location.distanceBetween(prev.first, prev.second, latLon.first, latLon.second, res)
            if (res[0] > 500f) return // GPS teleport spike — drop it
            if (res[0] < GPS_MIN_DISPLACEMENT_M && (nowMs - lastGpsMs) < GPS_SAMPLE_INTERVAL_MS) return
            gpsDistanceM += res[0]
        }
        lastGpsLoc = latLon
        lastGpsMs = nowMs
        pendingWaypoints.add(
            RideWaypointEntity(
                rideId = 0L,
                timestampMs = nowMs,
                latitude = latLon.first,
                longitude = latLon.second,
                speedKmh = speedKmh,
                isHarshBrake = isHarsh,
                isIsgStopped = isIsgStopped
            )
        )
    }

    private fun isGoodFix(loc: Location, nowMs: Long): Boolean {
        if (!loc.hasAccuracy() || loc.accuracy > MAX_GPS_ACCURACY_M) return false
        val age = nowMs - loc.time
        return age in -5_000L..GPS_MAX_FIX_AGE_MS
    }

    fun finalizeRide(avgMileageKmL: Float = 48.0f, nowMs: Long = System.currentTimeMillis()): RideSessionEntity? {
        val startMs = activeRideStartMs ?: return null
        activeRideStartMs = null
        stopGpsUpdates()

        val snap = sampler.snapshot()
        val durationSec = max(1, ((nowMs - startMs) / 1000L).toInt())
        val odoDistKm = max(0f, lastOdoKm - startOdoKm)
        val gpsDistKm = (gpsDistanceM / 1000.0).toFloat()
        val distKm = if (odoDistKm >= 0.05f) odoDistKm else gpsDistKm
        val movingSec = (movingMs / 1000L).toInt()

        // Micro-ride guard: discard parking shuffles / ghost fragments.
        if (distKm < MIN_RIDE_DISTANCE_KM || movingSec < MIN_RIDE_MOVING_SEC) {
            pendingWaypoints.clear()
            sampler.reset()
            gpsDistanceM = 0.0
            lastGpsLoc = null
            lastGpsMs = 0L
            return null
        }

        val safeMileage = max(15f, avgMileageKmL)
        val estFuel = distKm / safeMileage
        val estCost = estFuel * DEFAULT_FUEL_PRICE_INR

        val entity = RideSessionEntity(
            // Group by the day the ride started, not the day it was saved
            // (a ride crossing midnight would otherwise land on the next day).
            dateEpochDay = Instant.ofEpochMilli(startMs).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay(),
            startTimeMs = startMs,
            endTimeMs = nowMs,
            durationSec = durationSec,
            movingSec = movingSec,
            idleSec = (idleMs / 1000L).toInt(),
            isgActiveSec = snap.isgActiveSec,
            distanceKm = distKm,
            startOdometerKm = startOdoKm,
            endOdometerKm = lastOdoKm,
            topSpeedKmh = snap.topSpeedKmh,
            avgSpeedKmh = snap.avgSpeedKmh,
            ecoPct = snap.ecoPct,
            cruisePct = snap.cruisePct,
            powerPct = snap.powerPct,
            harshBrakeCount = snap.harshBrakeCount,
            smoothAccelPct = snap.smoothAccelPct,
            ecoScore = snap.ecoScore,
            estimatedFuelLiters = estFuel,
            estimatedCostInr = estCost,
            startBatteryV = startBattV,
            endBatteryV = endBattV,
            peakEngineTempStatus = peakTempC?.let { "${it}°C" } ?: "—",
            startFuelBars = startFuel,
            endFuelBars = endFuel,
            peakEngineTempC = peakTempC,
            maxEngineRpm = maxRpm,
            avgThrottlePct = if (throttleCount > 0) throttleSum.toFloat() / throttleCount else null,
            timeTo60Sec = bestTimeTo60,
            tripFMeters = maxTripFM,
            clusterAvgKmpl = lastClusterKmpl,
            clusterDteKm = lastClusterDte,
            serviceDue = seenServiceDue,
            milOn = seenMilOn,
            milBlinkCode = lastMilBlink,
            sideStandTriggered = seenSideStand,
        )

        val wps = pendingWaypoints.toList()
        pendingWaypoints.clear()

        if (dao != null) {
            scope.launch {
                val rideId = dao.insertRideSession(entity)
                wps.forEach { wp -> dao.insertWaypoint(wp.copy(rideId = rideId)) }
            }
        }
        return entity
    }

    @SuppressLint("MissingPermission")
    private fun startGpsUpdates() {
        val c = ctx ?: return
        if (gpsListener != null) return
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val listener = LocationListener { loc -> liveLocation = loc }
        gpsListener = listener
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 5f, listener, Looper.getMainLooper())
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 10f, listener, Looper.getMainLooper())
            }
        } catch (_: SecurityException) {
            gpsListener = null
        } catch (_: Exception) {
            gpsListener = null
        }
    }

    private fun stopGpsUpdates() {
        val c = ctx ?: return
        val listener = gpsListener ?: return
        gpsListener = null
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        runCatching { lm.removeUpdates(listener) }
    }
}