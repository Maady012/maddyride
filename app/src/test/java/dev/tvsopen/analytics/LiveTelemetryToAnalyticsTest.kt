package dev.tvsopen.analytics

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveTelemetryToAnalyticsTest {

    @Test
    fun liveOdometerAndFuelBarCaptureIsRecordedAnalyzedAndObservedForUi() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val db = AnalyticsDatabase(ctx)
        val dao = db.dao()
        val detector = FuelJumpDetector(ctx, dao)

        // 1. Live baseline riding at 2 bars (25%), 30 km/h, odo 1000.0 km
        detector.onSampleAndPersist(2, 25f, 30f, 1000.0f, 1_000L)
        detector.onSampleAndPersist(2, 25f, 32f, 1000.4f, 47_000L)

        // 2. Rider stops to refuel (0 km/h) -> fuel jumps to 6 bars (full, 100%)
        detector.onSampleAndPersist(6, 100f, 0f, 1000.4f, 60_000L)

        // 3. Rider rides away (> 5 km/h) for 45s -> auto-detected refill is recorded in SQLite
        detector.onSampleAndPersist(6, 100f, 28f, 1000.5f, 65_000L)
        val recorded = detector.onSampleAndPersist(6, 100f, 35f, 1001.0f, 111_000L)

        assertNotNull(recorded)
        val allAfterAuto = dao.observeAllRefills().first()
        assertEquals(1, allAfterAuto.size)
        assertEquals(2, allAfterAuto[0].preFillBars)
        assertEquals(6, allAfterAuto[0].postFillBars)
        assertEquals(3.4f, allAfterAuto[0].liters, 0.01f)
        assertTrue(allAfterAuto[0].isAutoDetected)

        // 4. Confirm refill and record a second refill after riding 140 km
        val confirmedFirst = allAfterAuto[0].copy(isConfirmed = true, costInr = 320f, pricePerLiter = 102.4f)
        dao.updateRefill(allAfterAuto[0], confirmedFirst)
        dao.insertRefill(
            RefillEntity(
                timestamp = 200_000L,
                odometerKm = 1141.0f,
                liters = 3.0f,
                costInr = 307.2f,
                pricePerLiter = 102.4f,
                preFillBars = 2,
                postFillBars = 6,
                preFillPct = 33.33f,
                postFillPct = 100f,
                isFullTank = false,
                isAutoDetected = false,
                isConfirmed = true,
            )
        )

        // 5. Verify AnalyticsCalculator analysis & UI-observed Flow results
        val uiRefills = dao.observeAllRefills().first()
        assertEquals(2, uiRefills.size)

        val segments = AnalyticsCalculator.computeSegments(uiRefills.sortedBy { it.timestamp })
        val avgKmL = AnalyticsCalculator.weightedAvgMileage(segments)
        assertNotNull(avgKmL)
        assertEquals(41.18f, avgKmL!!, 0.2f)

        val servicePred = AnalyticsCalculator.predictService(1141.0f, 35f)
        assertEquals(6000, servicePred.nextMilestoneKm)
        assertEquals("2nd Free Service", servicePred.tierLabel)

        db.close()
    }

    @Test
    fun keyOffDisconnectFinalizesRideReportIntoAnalyticsDatabase() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val db = AnalyticsDatabase(ctx)
        val dao = db.dao()
        val tracker = RideTrackerManager(ctx, dao, this)

        // Ride starts when speed > 3 km/h at odo 2000.0 km
        tracker.onTelemetryTick(isConnected = true, speedKmh = 25f, odometerKm = 2000.0f, avgMileageKmL = 45.0f, nowMs = 10_000L)
        tracker.onTelemetryTick(isConnected = true, speedKmh = 48f, odometerKm = 2004.5f, avgMileageKmL = 45.0f, nowMs = 310_000L)
        tracker.onTelemetryTick(isConnected = true, speedKmh = 32f, odometerKm = 2009.0f, avgMileageKmL = 45.0f, nowMs = 610_000L)

        // Key turned off (BLE disconnected) -> finalizes ride report
        val session = tracker.onTelemetryTick(isConnected = false, speedKmh = 0f, odometerKm = 2009.0f, avgMileageKmL = 45.0f, nowMs = 620_000L)
        assertNotNull(session)
        assertEquals(9.0f, session!!.distanceKm, 0.01f)
        assertEquals(48, session.topSpeedKmh)
        assertEquals(0.2f, session.estimatedFuelLiters, 0.01f)

        // Allow async dao.insertRideSession(entity) to complete and verify UI Flow
        delay(100)
        val uiRides = dao.observeAllRides().first()
        assertEquals(1, uiRides.size)
        assertEquals(9.0f, uiRides[0].distanceKm, 0.01f)
        assertEquals(2000.0f, uiRides[0].startOdometerKm, 0.01f)
        assertEquals(2009.0f, uiRides[0].endOdometerKm, 0.01f)

        db.close()
    }

    @Test
    fun tenHzBleFramesDoNotInflateMovingOrIdleSeconds() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val tracker = RideTrackerManager(ctx, null, this)
        // 100 frames at 100ms (10 Hz) = 10 seconds total (8s moving, 2s idle)
        for (i in 0 until 100) {
            val spd = if (i < 80) 30f else 0f
            tracker.onTelemetryTick(true, spd, 100.0f + i * 0.001f, nowMs = 1_000L + i * 100L)
        }
        val session = tracker.onTelemetryTick(false, 0f, 100.1f, nowMs = 11_000L)
        assertNotNull(session)
        assertEquals(10, session!!.durationSec)
        assertTrue(session.movingSec in 7..9)
        assertTrue(session.idleSec in 1..3)
    }
}