// Process bootstrap.
//
// Everything here is process-wide and must be in place whichever component
// Android starts first. It used to run in MainActivity.onCreate, so a process
// started by BootReceiver or VehiclePresenceService (no Activity) had no
// drivers registered: DriverRegistry handed a Jupiter the generic driver, and
// the log sink and ride log were attached only once RideService came up.

package dev.tvsopen

import android.app.Application
import dev.tvsopen.analytics.AnalyticsDatabase
import dev.tvsopen.analytics.CloudSyncManager
import dev.tvsopen.analytics.AnalyticsCalculator
import dev.tvsopen.analytics.FuelJumpDetector
import dev.tvsopen.analytics.ReminderNotifier
import dev.tvsopen.analytics.RideTrackerManager
import dev.tvsopen.transport.ConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import dev.tvsopen.log.Log
import dev.tvsopen.prefs.RidePrefs
import dev.tvsopen.session.LastTelemetryStore
import dev.tvsopen.session.Session
import java.io.File
import java.time.LocalDate

class TvsApp : Application() {
    companion object {
        lateinit var fuelDetector: FuelJumpDetector
            private set
        lateinit var rideTracker: RideTrackerManager
            private set
    }

    override fun onCreate() {
        super.onCreate()
        Nucleus.init()
        // The rotating file sink goes up before anything logs, so records from
        // a receiver or a service started with no UI still reach the file.
        Log.enableFileSink(File(filesDir, "logs"))
        // Ride history and the parked spot must be available even when the
        // process is started from boot or companion presence.
        Session.attachRideLog(this)
        Session.loadParked(this)
        Session.loadLastTelemetry(this)
        // Restore the riding state so the toggle reflects what survived a
        // restart rather than silently reverting to off.
        Session.setRideMode(RidePrefs.load(this).rideMode)
        CloudSyncManager.init(this)
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val analyticsDao = AnalyticsDatabase.get(this).dao()
        fuelDetector = FuelJumpDetector(this, analyticsDao)
        rideTracker = RideTrackerManager(this, analyticsDao, appScope)

        // One-time cleanup: drop ghost micro-rides saved before the micro-ride guard.
        appScope.launch { runCatching { analyticsDao.deleteGhostRides() } }

        suspend fun currentAvgMileage(): Float {
            val refills = analyticsDao.getAllRefillsOnce().sortedBy { it.timestamp }
            val segs = AnalyticsCalculator.computeSegments(refills)
            return AnalyticsCalculator.weightedAvgMileage(segs) ?: 48.0f
        }

        // Service / document reminders: at most one notification per day, and
        // only when something is due or due soon.
        suspend fun checkReminders() {
            runCatching {
                ReminderNotifier.checkAndNotify(
                    this@TvsApp,
                    RidePrefs.load(this@TvsApp).lastOdometerKm,
                    null,
                    LocalDate.now().toEpochDay(),
                )
            }
        }
        appScope.launch { checkReminders() }

        appScope.launch {
            var lastSavedSig = ""
            var lastSavedAt = 0L
            Session.telemetry.collect { t ->
                // Persist the last known values for the offline dashboard.
                // Throttled: frames arrive many times a second, prefs writes
                // should be rare, and a value change still goes out promptly.
                val wallNow = System.currentTimeMillis()
                if (t.lastFrameAt > 0L) {
                    val sig = LastTelemetryStore.signature(t)
                    val due = wallNow - lastSavedAt >= 5_000L &&
                        (sig != lastSavedSig || wallNow - lastSavedAt >= 30_000L)
                    if (due) {
                        LastTelemetryStore.save(this@TvsApp, t)
                        lastSavedSig = sig
                        lastSavedAt = wallNow
                    }
                }
                val nowMs = if (t.lastFrameAt > 0L) t.lastFrameAt else wallNow
                val connected = Session.connection.value.state == ConnectionState.CONNECTED

                // Always capture cluster telemetry (battery, temp, fuel, rpm, etc.)
                // even when stationary — this fixes blank Ride Details fields on connect
                rideTracker.onClusterTelemetry(t)

                val odo = t.odometerKm ?: return@collect
                RidePrefs.load(this@TvsApp).lastOdometerKm = odo.toFloat()
                val spd = t.speedKmh ?: return@collect

                rideTracker.onTelemetryTick(
                    isConnected = connected,
                    speedKmh = spd.toFloat(),
                    odometerKm = odo.toFloat(),
                    isgActive = false,
                    avgMileageKmL = currentAvgMileage(),
                    nowMs = nowMs,
                )
                val bars = t.fuelBars ?: return@collect
                fuelDetector.onSampleAndPersist(
                    currentBars = bars,
                    currentPct = (bars * FuelJumpDetector.PCT_PER_BAR).coerceIn(0f, 100f),
                    speedKmh = spd.toFloat(),
                    odometerKm = odo.toFloat(),
                    nowMs = nowMs,
                )
            }
        }
        appScope.launch {
            Session.connection.collect { conn ->
                if (conn.state != ConnectionState.CONNECTED && rideTracker.activeRideStartMs != null) {
                    rideTracker.finalizeRide(avgMileageKmL = currentAvgMileage())
                    appScope.launch { checkReminders() }
                }
                // On every drop, save the final values immediately so the
                // offline dashboard has the freshest reading, even if the
                // throttled periodic save above did not fire yet.
                if (conn.state != ConnectionState.CONNECTED) {
                    val t = Session.telemetry.value
                    if (t.lastFrameAt > 0L) LastTelemetryStore.save(this@TvsApp, t)
                }
            }
        }
    }
}
