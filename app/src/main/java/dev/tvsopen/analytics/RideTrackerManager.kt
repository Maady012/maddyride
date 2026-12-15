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
import java.time.LocalDate
import kotlin.math.max

class RideTrackerManager(
    private val ctx: Context? = null,
    private val dao: AnalyticsDao? = null,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO)
) {
    companion object {
        const val START_SPEED_KMH = 3.0f
        const val GPS_SAMPLE_INTERVAL_MS = 3_000L
        const val GPS_MIN_DISPLACEMENT_M = 10.0f
        const val IDLE_FINALIZE_MS = 180_000L // 3 minutes
        const val DEFAULT_FUEL_PRICE_INR = 102.0f
    }

    var activeRideStartMs: Long? = null
        private set
    private var startOdoKm: Float = 0f
    private var lastOdoKm: Float = 0f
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

        if (activeRideStartMs == null) {
            if (speedKmh > START_SPEED_KMH) {
                activeRideStartMs = nowMs
                startOdoKm = odometerKm
                lastOdoKm = odometerKm
                lastSampleMs = nowMs
                zeroSpeedSinceMs = null
                movingMs = 0L
                idleMs = 0L
                pendingWaypoints.clear()
                startGpsUpdates()
            } else {
                return null
            }
        }

        lastOdoKm = max(lastOdoKm, odometerKm)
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
            val loc: Location = liveLocation ?: try {
                lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                    ?: return
            } catch (_: SecurityException) {
                return
            }
            loc.latitude to loc.longitude
        }
        val prev = lastGpsLoc
        if (prev != null && overrideLocation == null) {
            val res = FloatArray(1)
            Location.distanceBetween(prev.first, prev.second, latLon.first, latLon.second, res)
            if (res[0] < GPS_MIN_DISPLACEMENT_M && (nowMs - lastGpsMs) < GPS_SAMPLE_INTERVAL_MS) return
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

    fun finalizeRide(avgMileageKmL: Float = 48.0f, nowMs: Long = System.currentTimeMillis()): RideSessionEntity? {
        val startMs = activeRideStartMs ?: return null
        activeRideStartMs = null
        stopGpsUpdates()

        val snap = sampler.snapshot()
        val durationSec = max(1, ((nowMs - startMs) / 1000L).toInt())
        val distKm = max(0f, lastOdoKm - startOdoKm)
        val safeMileage = max(15f, avgMileageKmL)
        val estFuel = distKm / safeMileage
        val estCost = estFuel * DEFAULT_FUEL_PRICE_INR

        val entity = RideSessionEntity(
            dateEpochDay = LocalDate.now().toEpochDay(),
            startTimeMs = startMs,
            endTimeMs = nowMs,
            durationSec = durationSec,
            movingSec = (movingMs / 1000L).toInt(),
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
            startBatteryV = null,
            endBatteryV = null,
            peakEngineTempStatus = "—"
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