package dev.tvsopen.analytics

import dev.tvsopen.session.LastTelemetryStore
import dev.tvsopen.session.Telemetry
import dev.tvsopen.session.formatLastUpdated
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class FuelReportCalculatorTest {

    private fun refill(
        id: Long,
        timestamp: Long,
        odo: Float,
        liters: Float,
        cost: Float = 0f,
        preBars: Int = 2,
        postBars: Int = 6,
        full: Boolean = false,
    ) = RefillEntity(
        id = id,
        timestamp = timestamp,
        odometerKm = odo,
        liters = liters,
        costInr = cost,
        pricePerLiter = if (liters > 0f) cost / liters else 0f,
        preFillBars = preBars,
        postFillBars = postBars,
        preFillPct = preBars * 100f / 6f,
        postFillPct = postBars * 100f / 6f,
        isFullTank = full,
        isAutoDetected = false,
        isConfirmed = true,
    )

    @Test
    fun validateRefillInputRejectsBadValues() {
        assertNull(AnalyticsCalculator.validateRefillInput(1200f, 3.5f, 350f))
        assertNotNull(AnalyticsCalculator.validateRefillInput(0f, 3.5f, 350f))
        assertNotNull(AnalyticsCalculator.validateRefillInput(null, 3.5f, 350f))
        assertNotNull(AnalyticsCalculator.validateRefillInput(1200f, 0f, 350f))
        assertNotNull(AnalyticsCalculator.validateRefillInput(1200f, 11f, 350f))
        assertNotNull(AnalyticsCalculator.validateRefillInput(1200f, 3.5f, -5f))
    }

    @Test
    fun fullToFullUsesPumpLitresAtSecondFillAsExact() {
        // Both fills full: the 3.0 L pumped at the second fill is exactly what
        // was burned over 120 km -> 40.0 km/L, marked exact.
        val r1 = refill(1, 1000L, 1000f, 2.5f, 250f, preBars = 2, postBars = 6, full = true)
        val r2 = refill(2, 2000L, 1120f, 3.0f, 300f, preBars = 2, postBars = 6, full = true)
        val seg = AnalyticsCalculator.computeSegments(listOf(r1, r2))[1]
        assertEquals(40f, seg.segmentMileageKmL!!, 0.05f)
        assertEquals(120f, seg.distanceKm!!, 0.01f)
        assertEquals(3.0f, seg.fuelConsumedLiters!!, 0.01f)
        assertEquals(2.5f, seg.costPerKm!!, 0.01f)
        assertTrue(seg.isExact)
    }

    @Test
    fun shortOrTinySegmentsAreIgnoredAsNoise() {
        val r1 = refill(1, 1000L, 1000f, 3.0f, 300f, preBars = 2, postBars = 6, full = true)
        val r2 = refill(2, 2000L, 1010f, 0.3f, 30f, preBars = 5, postBars = 6, full = true)
        val seg = AnalyticsCalculator.computeSegments(listOf(r1, r2))[1]
        assertNull(seg.segmentMileageKmL)
        assertFalse(seg.isExact)
    }

    @Test
    fun weightedAveragePrefersExactSegmentsWhenAvailable() {
        // Estimated segment 50 km/L, exact segment 40 km/L -> headline uses exact.
        val r1 = refill(1, 1000L, 1000f, 2.0f, 200f, preBars = 4, postBars = 4, full = false)
        val r2 = refill(2, 2000L, 1140f, 2.0f, 200f, preBars = 1, postBars = 5, full = false)
        val r3 = refill(3, 3000L, 1260f, 3.0f, 300f, preBars = 2, postBars = 6, full = true)
        val r4 = refill(4, 4000L, 1380f, 3.0f, 300f, preBars = 2, postBars = 6, full = true)
        val segs = AnalyticsCalculator.computeSegments(listOf(r1, r2, r3, r4))
        assertFalse(segs[1].isExact)
        assertTrue(segs[3].isExact)
        assertEquals(40f, AnalyticsCalculator.weightedAvgMileage(segs)!!, 0.05f)
        assertTrue(AnalyticsCalculator.hasExactMileage(segs))
    }

    @Test
    fun suggestionsExplainHowToGetExactMileageWithNoData() {
        val tips = AnalyticsCalculator.mileageSuggestions(emptyList(), emptyList(), null)
        assertEquals(1, tips.size)
        assertTrue(tips[0].detail.contains("Full Tank"))
    }

    @Test
    fun suggestionsFlagPowerZoneAndHarshBrakesFromRides() {
        fun ride(i: Long, power: Float, harsh: Int, smooth: Float) = RideSessionEntity(
            id = i, dateEpochDay = 20000L, startTimeMs = i * 1_000_000L,
            endTimeMs = i * 1_000_000L + 600_000L, durationSec = 600, movingSec = 500,
            idleSec = 100, isgActiveSec = 100, distanceKm = 12f, startOdometerKm = 1000f,
            endOdometerKm = 1012f, topSpeedKmh = 70, avgSpeedKmh = 35f, ecoPct = 40f,
            cruisePct = 30f, powerPct = power, harshBrakeCount = harsh, smoothAccelPct = smooth,
            ecoScore = 65, estimatedFuelLiters = 0.3f, estimatedCostInr = 30f,
        )
        val r1 = refill(1, 1000L, 1000f, 3.0f, 300f, preBars = 2, postBars = 6, full = true)
        val r2 = refill(2, 2000L, 1120f, 3.0f, 300f, preBars = 2, postBars = 6, full = true)
        val segs = AnalyticsCalculator.computeSegments(listOf(r1, r2))
        val rides = listOf(ride(1, 40f, 2, 70f), ride(2, 45f, 3, 65f))
        val tips = AnalyticsCalculator.mileageSuggestions(segs, rides, 55)
        assertTrue(tips.any { it.title.contains("above 65 km/h") || it.detail.contains("Power zone") })
        assertTrue(tips.any { it.title.contains("braking") })
        assertTrue(tips.any { it.detail.contains("smooth") })
        assertTrue(tips.any { it.title.contains("Cluster reads") })
        // Idle > 15% gives a switch-off tip, but never claims a measured ISG %
        // (the telemetry has no ISG flag, so that figure would always be 0).
        assertTrue(tips.any { it.title.contains("Switch off") })
        assertFalse(tips.any { it.detail.contains("ISG covers") })
        assertTrue(tips.size <= 5)
    }

    @Test
    fun barDropBetweenFillsIsCountedUsingSixBarGauge() {
        // Previous fill pre=4 bars, then before the next fill gauge reads 1 bar:
        // 3 bars of the 5.1 L tank (2.55 L) were burned between fills.
        val r1 = refill(1, 1000L, 1000f, 1.0f, 100f, preBars = 4, postBars = 4)
        val r2 = refill(2, 2000L, 1120f, 2.0f, 200f, preBars = 1, postBars = 5)
        val seg = AnalyticsCalculator.computeSegments(listOf(r1, r2))[1]
        assertEquals(1.0f + 5.1f * 3f / 6f, seg.fuelConsumedLiters!!, 0.01f)
        assertEquals(120f / 3.55f, seg.segmentMileageKmL!!, 0.05f)
    }

    @Test
    fun warningsFlagBackwardsOdometerAndOversizedFill() {
        val good = listOf(
            refill(1, 1000L, 1000f, 3f),
            refill(2, 2000L, 1120f, 3f),
        )
        assertTrue(AnalyticsCalculator.refillWarnings(good).isEmpty())

        val bad = listOf(
            refill(1, 1000L, 1200f, 3f),
            refill(2, 2000L, 1100f, 6f),
        )
        val w = AnalyticsCalculator.refillWarnings(bad)
        assertTrue(w.any { "Odometer" in it })
        assertTrue(w.any { "larger than" in it })
    }

    @Test
    fun performanceSummaryAggregatesRides() {
        fun ride(id: Long, dist: Float, top: Int, eco: Int, cluster: Int?) = RideSessionEntity(
            id = id,
            dateEpochDay = 20000L,
            startTimeMs = id * 1000L,
            endTimeMs = id * 1000L + 60_000L,
            durationSec = 600,
            movingSec = 500,
            idleSec = 100,
            isgActiveSec = 0,
            distanceKm = dist,
            startOdometerKm = 1000f,
            endOdometerKm = 1000f + dist,
            topSpeedKmh = top,
            avgSpeedKmh = 30f,
            ecoPct = 60f,
            cruisePct = 20f,
            powerPct = 20f,
            harshBrakeCount = 1,
            smoothAccelPct = 90f,
            ecoScore = eco,
            estimatedFuelLiters = dist / 50f,
            estimatedCostInr = dist * 2f,
            clusterAvgKmpl = cluster,
        )
        val summary = AnalyticsCalculator.performanceSummary(
            listOf(ride(1, 10f, 45, 80, 50), ride(2, 20f, 55, 90, 54))
        )
        assertEquals(2, summary.rideCount)
        assertEquals(30f, summary.totalDistanceKm, 0.01f)
        assertEquals(1200, summary.totalDurationSec)
        assertEquals(0.6f, summary.estFuelLiters, 0.01f)
        assertEquals(85, summary.avgEcoScore)
        assertEquals(90, summary.bestEcoScore)
        assertEquals(55, summary.topSpeedKmh)
        assertEquals(2, summary.totalHarshBrakes)
        assertEquals(52, summary.clusterAvgKmpl)
    }

    @Test
    fun monthlyFuelSummaryGroupsByMonth() {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val jan = fmt.parse("2026-01-15")!!.time
        val feb = fmt.parse("2026-02-10")!!.time
        val refills = listOf(
            refill(1, jan, 1000f, 3f, 300f),
            refill(2, feb, 1120f, 2f, 210f),
        )
        val rideJan = RideSessionEntity(
            id = 1, dateEpochDay = 20000L, startTimeMs = jan, endTimeMs = jan + 60_000L,
            durationSec = 600, movingSec = 500, idleSec = 100, isgActiveSec = 0,
            distanceKm = 120f, startOdometerKm = 1000f, endOdometerKm = 1120f,
            topSpeedKmh = 50, avgSpeedKmh = 30f, ecoPct = 60f, cruisePct = 20f,
            powerPct = 20f, harshBrakeCount = 0, smoothAccelPct = 90f, ecoScore = 80,
            estimatedFuelLiters = 2.5f, estimatedCostInr = 250f,
        )
        val summary = AnalyticsCalculator.monthlyFuelSummary(refills, listOf(rideJan))
        assertEquals(2, summary.size)
        assertEquals("2026-02", summary[0].monthKey)
        assertEquals(1, summary[0].fills)
        assertEquals(210f, summary[0].costInr, 0.01f)
        // The segment ending at the Feb fill covers the 120 km since the Jan
        // fill on 3.0 L -> 40 km/L, assigned to the month it was pumped.
        assertEquals(120f, summary[0].distanceKm, 0.01f)
        assertEquals(40f, summary[0].mileageKmL!!, 0.01f)
        assertEquals("2026-01", summary[1].monthKey)
        assertEquals(120f, summary[1].distanceKm, 0.01f)
        // No usable segment ends in January, so no guessed km/L for that month.
        assertNull(summary[1].mileageKmL)
    }

    @Test
    fun trackedBurnExcludesTheFirstFill() {
        val r1 = refill(1, 1000L, 1000f, 3.0f, 300f)
        val r2 = refill(2, 2000L, 1120f, 2.4f, 240f)
        val (km, cost) = AnalyticsCalculator.trackedBurn(listOf(r1, r2))
        assertEquals(120f, km, 0.01f)
        assertEquals(240f, cost, 0.01f)
        assertEquals(0f, AnalyticsCalculator.trackedBurn(listOf(r1)).first, 0.01f)
    }

    @Test
    fun lastTelemetrySnapshotRoundTripsAndKeepsTimestamp() {
        val original = Telemetry(
            odometerKm = 1234.5,
            fuelBars = 4,
            topSpeedKmh = 68,
            averageSpeedKmh = 34,
            avgEconomyKmpl = 56,
            batteryVoltage = 124,
            tripStatus = 1,
            milOn = false,
            engineTempC = 72,
            softwareVersion = "0x2A",
            lastFrameAt = 1_700_000_000_000L,
        )
        val decoded = LastTelemetryStore.decode(LastTelemetryStore.encode(original))
        assertNotNull(decoded)
        assertEquals(1234.5, decoded!!.odometerKm!!, 0.001)
        assertEquals(4, decoded.fuelBars)
        assertEquals(68, decoded.topSpeedKmh)
        assertEquals(56, decoded.avgEconomyKmpl)
        assertEquals(124, decoded.batteryVoltage)
        assertEquals(1, decoded.tripStatus)
        assertFalse(decoded.milOn!!)
        assertEquals("0x2A", decoded.softwareVersion)
        assertEquals(original.lastFrameAt, decoded.lastFrameAt)
        assertNull(LastTelemetryStore.decode("garbage"))
        assertNull(LastTelemetryStore.decode(null))
    }

    @Test
    fun lastUpdatedFormatsAge() {
        val now = 1_800_000_000_000L
        assertEquals("just now", formatLastUpdated(now - 10_000L, now))
        assertEquals("5 min ago", formatLastUpdated(now - 5 * 60_000L, now))
        assertTrue(formatLastUpdated(now - 5 * 3_600_000L, now).contains(":"))
        assertEquals("unknown", formatLastUpdated(0L, now))
    }
}
