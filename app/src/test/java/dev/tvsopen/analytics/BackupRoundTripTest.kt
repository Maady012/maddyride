package dev.tvsopen.analytics

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A backup is only useful if it restores what it saved. These tests export,
 * wipe the database, import, and compare the fields the UI actually shows —
 * including the ones a partial export used to drop (notes, battery, RPM,
 * service flags, route waypoints).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupRoundTripTest {

    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dbName = "jupiter_analytics.db"
    private val uri = Uri.parse("content://dev.tvsopen.test/backup.json")

    @After
    fun cleanUp() {
        ctx.deleteDatabase(dbName)
    }

    @Test
    fun exportThenImportKeepsEveryFieldIncludingNotesAndRoute() = runBlocking {
        ctx.deleteDatabase(dbName)
        val db = AnalyticsDatabase(ctx)
        val dao = db.dao()
        dao.insertRefill(
            RefillEntity(
                timestamp = 1_000L,
                odometerKm = 1000f,
                liters = 3.2f,
                costInr = 326.4f,
                pricePerLiter = 102f,
                preFillBars = 2,
                postFillBars = 6,
                preFillPct = 33.3f,
                postFillPct = 100f,
                isFullTank = true,
                isAutoDetected = false,
                isConfirmed = true,
                notes = "HP pump, paid cash",
            )
        )
        val rideId = dao.insertRideSession(
            RideSessionEntity(
                dateEpochDay = 20_000L,
                startTimeMs = 1_000L,
                endTimeMs = 601_000L,
                durationSec = 600,
                movingSec = 540,
                idleSec = 60,
                isgActiveSec = 0,
                distanceKm = 5.5f,
                startOdometerKm = 1000f,
                endOdometerKm = 1005.5f,
                topSpeedKmh = 48,
                avgSpeedKmh = 33f,
                ecoPct = 80f,
                cruisePct = 10f,
                powerPct = 10f,
                harshBrakeCount = 1,
                smoothAccelPct = 95f,
                ecoScore = 92,
                estimatedFuelLiters = 0.11f,
                estimatedCostInr = 11f,
                startBatteryV = 12.4f,
                endBatteryV = 12.3f,
                peakEngineTempStatus = "Warm",
                startFuelBars = 6,
                endFuelBars = 5,
                peakEngineTempC = 87,
                maxEngineRpm = 6200,
                avgThrottlePct = 42f,
                timeTo60Sec = 9.5f,
                tripFMeters = 1250,
                clusterAvgKmpl = 52,
                clusterDteKm = 240,
                serviceDue = true,
                milOn = true,
                milBlinkCode = 3,
                sideStandTriggered = true,
            )
        )
        dao.insertWaypoint(
            RideWaypointEntity(
                rideId = rideId, timestampMs = 2_000L, latitude = 12.9,
                longitude = 77.5, speedKmh = 31f, isHarshBrake = true,
            )
        )
        dao.insertWaypoint(
            RideWaypointEntity(
                rideId = rideId, timestampMs = 3_000L, latitude = 12.91,
                longitude = 77.51, speedKmh = 0f, isIsgStopped = true,
            )
        )

        val out = ByteArrayOutputStream()
        shadowOf(ctx.contentResolver).registerOutputStream(uri, out)
        assertTrue(AnalyticsBackupManager.exportToUri(ctx, uri, dao))
        val json = out.toString("UTF-8")
        assertTrue(json.contains("waypoints"))
        assertTrue(json.contains("HP pump, paid cash"))

        db.close()
        ctx.deleteDatabase(dbName)

        val restored = AnalyticsDatabase(ctx)
        val restoredDao = restored.dao()
        shadowOf(ctx.contentResolver).registerInputStream(
            uri,
            ByteArrayInputStream(json.toByteArray()),
        )
        assertEquals(4, AnalyticsBackupManager.importFromUri(ctx, uri, restoredDao))

        val refill = restoredDao.getAllRefillsOnce().single()
        assertEquals("HP pump, paid cash", refill.notes)
        assertTrue(refill.isConfirmed)
        assertEquals(3.2f, refill.liters, 0.01f)

        val ride = restoredDao.getAllRidesOnce().single()
        assertEquals(12.4f, ride.startBatteryV!!, 0.01f)
        assertEquals(12.3f, ride.endBatteryV!!, 0.01f)
        assertEquals(87, ride.peakEngineTempC)
        assertEquals(6200, ride.maxEngineRpm)
        assertEquals(42f, ride.avgThrottlePct!!, 0.01f)
        assertEquals(9.5f, ride.timeTo60Sec!!, 0.01f)
        assertEquals(1250, ride.tripFMeters)
        assertEquals(52, ride.clusterAvgKmpl)
        assertEquals(240, ride.clusterDteKm)
        assertEquals(3, ride.milBlinkCode)
        assertTrue(ride.serviceDue)
        assertTrue(ride.milOn)
        assertTrue(ride.sideStandTriggered)
        assertEquals("Warm", ride.peakEngineTempStatus)

        val waypoints = restoredDao.getWaypointsForRideOnce(ride.id)
        assertEquals(2, waypoints.size)
        assertTrue(waypoints.any { it.isHarshBrake })
        assertTrue(waypoints.any { it.isIsgStopped })
        restored.close()
    }

    @Test
    fun olderBackupWithoutNewFieldsStillImports() = runBlocking {
        ctx.deleteDatabase(dbName)
        val legacyJson = """
            {"version":2,"refills":[{"timestamp":1,"odometerKm":100.0,"liters":2.0,
            "costInr":200.0,"pricePerLiter":100.0,"preFillBars":2,"postFillBars":4,
            "preFillPct":33.0,"postFillPct":66.0,"isFullTank":false,
            "isAutoDetected":true,"isConfirmed":false}],
            "rideSessions":[{"dateEpochDay":20000,"startTimeMs":1,"durationSec":600,
            "distanceKm":3.0,"topSpeedKmh":40,"avgSpeedKmh":20.0,"ecoPct":70.0,
            "cruisePct":10.0,"powerPct":20.0,"harshBrakeCount":0,
            "smoothAccelPct":90.0,"ecoScore":80}]}
        """.trimIndent()

        val db = AnalyticsDatabase(ctx)
        shadowOf(ctx.contentResolver).registerInputStream(
            uri,
            ByteArrayInputStream(legacyJson.toByteArray()),
        )
        assertEquals(2, AnalyticsBackupManager.importFromUri(ctx, uri, db.dao()))

        val refill = db.dao().getAllRefillsOnce().single()
        assertEquals("", refill.notes)
        val ride = db.dao().getAllRidesOnce().single()
        assertEquals(3.0f, ride.distanceKm, 0.01f)
        assertEquals("—", ride.peakEngineTempStatus)
        db.close()
    }
}
