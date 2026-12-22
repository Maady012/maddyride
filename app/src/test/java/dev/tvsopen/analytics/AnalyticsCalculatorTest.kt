package dev.tvsopen.analytics

import org.junit.Assert.*
import org.junit.Test

class AnalyticsCalculatorTest {

    @Test
    fun ignoresSloshUpTo2Bars() {
        val detector = FuelJumpDetector()
        assertNull(detector.onSample(3, 37.5f, 20f, 1000f, 0L))
        assertNull(detector.onSample(3, 37.5f, 20f, 1001f, 46_000L))
        assertNull(detector.onSample(5, 62.5f, 20f, 1002f, 47_000L))
        assertNull(detector.onSample(5, 62.5f, 20f, 1003f, 93_000L))
    }

    @Test
    fun triggersOnMoreThan2BarJumpAfter45s() {
        val detector = FuelJumpDetector()
        assertNull(detector.onSample(2, 33.3f, 25f, 1000f, 0L))
        assertNull(detector.onSample(2, 33.3f, 25f, 1001f, 46_000L))
        assertNull(detector.onSample(6, 100f, 25f, 1010f, 46_500L))
        val refill = detector.onSample(6, 100f, 25f, 1011f, 93_000L)
        assertNotNull(refill)
        assertTrue(refill!!.isAutoDetected)
        assertFalse(refill.isConfirmed)
        assertFalse(refill.isFullTank)
        assertEquals(3.4f, refill.liters, 0.01f)
    }

    @Test
    fun levelAdjustedMileageAcrossMixedPartialAndFull() {
        val r1 = RefillEntity(1, 1000L, 1000f, 2.5f, 250f, 100f, 2, 6, 25f, 75f, isFullTank = false, isAutoDetected = true, isConfirmed = true)
        val r2 = RefillEntity(2, 2000L, 1120f, 3.0f, 300f, 100f, 2, 8, 25f, 100f, isFullTank = true, isAutoDetected = false, isConfirmed = true)
        val segs = AnalyticsCalculator.computeSegments(listOf(r1, r2))
        assertEquals(2, segs.size)
        assertEquals(48.0f, segs[1].segmentMileageKmL!!, 0.05f)
        val avg = AnalyticsCalculator.weightedAvgMileage(segs)
        assertEquals(48.0f, avg!!, 0.05f)
    }

    @Test
    fun gaugeEstimateCalibratesFromFullTankFills() {
        fun full(id: Long, odo: Float, pre: Int, litres: Float) = RefillEntity(
            id, id * 1000L, odo, litres, litres * 100f, 100f, pre, 6,
            pre * 100f / 6f, 100f, isFullTank = true, isAutoDetected = false, isConfirmed = true
        )
        val r1 = full(1, 1000f, 2, 2.8f)
        val r2 = full(2, 1120f, 2, 2.8f)
        // Two full fills from 2 bars with 2.8 L added -> 0.70 L per bar.
        assertEquals(0.7f, AnalyticsCalculator.calibratedLitersPerBar(listOf(r1, r2)), 0.02f)
        // One sample is not enough: fall back to the 0.85 L assumption.
        assertEquals(
            AnalyticsCalculator.DEFAULT_LITERS_PER_BAR,
            AnalyticsCalculator.calibratedLitersPerBar(listOf(r1)),
            0.001f,
        )
        // A partial fill after the calibrated full fills uses 0.70 L/bar:
        // 2.8 L added at r2 + (2 - 3) bars × 0.70 = 2.1 L over 126 km = 60 km/L.
        val r3 = RefillEntity(
            3, 3000L, 1246f, 1.0f, 100f, 100f, 3, 4,
            50f, 66f, isFullTank = false, isAutoDetected = false, isConfirmed = true
        )
        val seg = AnalyticsCalculator.computeSegments(listOf(r1, r2, r3))[2]
        assertEquals(60f, seg.segmentMileageKmL!!, 0.5f)
    }

    @Test
    fun ecoScoreAndHarshBrakeDebounce() {
        val sampler = BehaviorSampler()
        sampler.onTick(40f, false, 0L)
        sampler.onTick(20f, false, 1000L)
        sampler.onTick(5f, false, 2000L)
        val snap = sampler.snapshot()
        assertEquals(1, snap.harshBrakeCount)
        val (score, label) = AnalyticsCalculator.computeEcoScore(80f, 95f, 5f, 1)
        assertTrue(score in 70..100)
        assertTrue(label.isNotEmpty())
    }

    @Test
    fun harshBrakeIsDetectedFromTenHzFramesUsingElapsedTime() {
        // Frames arrive every 100 ms: 1 s at 60 km/h then down to 50 km/h.
        // Comparing per-frame deltas (old bug) needed >28 km/h in one frame.
        val sampler = BehaviorSampler()
        for (i in 0..10) sampler.onTick(60f, false, i * 100L)
        for (i in 11..16) sampler.onTick(50f, false, i * 100L)
        assertEquals(1, sampler.snapshot().harshBrakeCount)
    }

    @Test
    fun zonePercentagesAreTimeSharesNotFrameCounts() {
        val sampler = BehaviorSampler()
        // 1 s idle then 9 s at 40 km/h, sampled every 100 ms.
        for (i in 0..10) sampler.onTick(0f, false, i * 100L)
        for (i in 11..100) sampler.onTick(40f, false, i * 100L)
        val snap = sampler.snapshot()
        assertEquals(10f, snap.idlePct, 3f)
        assertEquals(90f, snap.ecoPct, 3f)
        assertEquals(40f, snap.avgSpeedKmh, 4f)
    }

    @Test
    fun serviceMilestonePrediction() {
        val p1 = AnalyticsCalculator.predictService(500f, 25f)
        assertEquals(750, p1.nextMilestoneKm)
        assertEquals("1st Free Service", p1.tierLabel)

        val p2 = AnalyticsCalculator.predictService(5120f, 40f)
        assertEquals(6000, p2.nextMilestoneKm)
        assertEquals(880, p2.remainingKm)
        assertEquals(22, p2.estimatedDays)
        assertEquals("2nd Free Service", p2.tierLabel)

        // No riding in the last 30 days -> distance only, no invented days.
        assertNull(AnalyticsCalculator.predictService(5120f, null).estimatedDays)
        assertNull(AnalyticsCalculator.predictService(5120f, 0f).estimatedDays)
    }
}
