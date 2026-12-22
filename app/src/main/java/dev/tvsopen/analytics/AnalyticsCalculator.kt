package dev.tvsopen.analytics

import dev.tvsopen.session.Telemetry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

data class RefillSegmentResult(
    val refill: RefillEntity,
    val segmentMileageKmL: Float?,
    val isPendingCalibration: Boolean,
    val distanceKm: Float? = null,
    val fuelConsumedLiters: Float? = null,
    val costPerKm: Float? = null,
)

data class PerformanceSummary(
    val rideCount: Int,
    val totalDistanceKm: Float,
    val totalDurationSec: Int,
    val estFuelLiters: Float,
    val estCostInr: Float,
    val avgEcoScore: Int,
    val bestEcoScore: Int,
    val topSpeedKmh: Int,
    val avgSpeedKmh: Float,
    val totalHarshBrakes: Int,
    val clusterAvgKmpl: Int?,
)

data class MonthlyFuelSummary(
    val monthKey: String,
    val fills: Int,
    val liters: Float,
    val costInr: Float,
    val distanceKm: Float,
    val mileageKmL: Float?,
)

data class ServicePrediction(
    val nextMilestoneKm: Int,
    val remainingKm: Int,
    val estimatedDays: Int,
    val tierLabel: String
)

data class BehaviorStats(
    val topSpeedKmh: Int,
    val avgSpeedKmh: Float,
    val ecoPct: Float,
    val cruisePct: Float,
    val powerPct: Float,
    val idlePct: Float,
    val isgActiveSec: Int,
    val harshBrakeCount: Int,
    val smoothAccelPct: Float,
    val ecoScore: Int,
    val profileLabel: String
)

object AnalyticsCalculator {
    /** Jupiter 125 official tank size (TVS manual). */
    const val TANK_LITERS = 5.1f
    const val RESERVE_LITERS = 0.8f

    fun currentTankLiters(fuelPct: Float): Float =
        TANK_LITERS * (fuelPct.coerceIn(0f, 100f) / 100f)

    /**
     * Computes segment mileage across every consecutive pair of refills (partial >2 bars or full).
     * Expects [chronologicalRefills] sorted oldest -> newest.
     *
     * Uses the gauge bars recorded on each fill, not the stored percentage:
     * old rows were saved on an 8-bar scale while the cluster has six bars,
     * so bars are the reliable common unit. The fuel added at the previous
     * fill plus the drop in level (in bars) since then is what this segment
     * burned.
     */
    fun computeSegments(chronologicalRefills: List<RefillEntity>): List<RefillSegmentResult> {
        if (chronologicalRefills.isEmpty()) return emptyList()
        val out = mutableListOf<RefillSegmentResult>()
        out.add(RefillSegmentResult(chronologicalRefills.first(), null, true))
        for (i in 1 until chronologicalRefills.size) {
            val prev = chronologicalRefills[i - 1]
            val curr = chronologicalRefills[i]
            val barDiff = (prev.preFillBars - curr.preFillBars).toFloat()
            val levelAdjust = TANK_LITERS * (barDiff / Telemetry.FUEL_BAR_MAX.toFloat())
            val fuelConsumed = prev.liters + levelAdjust
            val dist = curr.odometerKm - prev.odometerKm
            val kmpl = if (fuelConsumed > 0.05f && dist > 0f) dist / fuelConsumed else -1f
            val valid = kmpl in 15.0f..85.0f
            out.add(
                RefillSegmentResult(
                    refill = curr,
                    segmentMileageKmL = if (valid) kmpl else null,
                    isPendingCalibration = !valid,
                    distanceKm = if (dist > 0f) dist else null,
                    fuelConsumedLiters = if (fuelConsumed > 0.05f) fuelConsumed else null,
                    costPerKm = if (valid && dist > 0f) curr.costInr / dist else null,
                )
            )
        }
        return out
    }

    /** Ribbon totals across every ride session stored locally. */
    fun performanceSummary(rides: List<RideSessionEntity>): PerformanceSummary {
        if (rides.isEmpty()) {
            return PerformanceSummary(
                rideCount = 0,
                totalDistanceKm = 0f,
                totalDurationSec = 0,
                estFuelLiters = 0f,
                estCostInr = 0f,
                avgEcoScore = 0,
                bestEcoScore = 0,
                topSpeedKmh = 0,
                avgSpeedKmh = 0f,
                totalHarshBrakes = 0,
                clusterAvgKmpl = null,
            )
        }
        val cluster = rides.mapNotNull { it.clusterAvgKmpl }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
        return PerformanceSummary(
            rideCount = rides.size,
            totalDistanceKm = rides.sumOf { it.distanceKm.toDouble() }.toFloat(),
            totalDurationSec = rides.sumOf { it.durationSec },
            estFuelLiters = rides.sumOf { it.estimatedFuelLiters.toDouble() }.toFloat(),
            estCostInr = rides.sumOf { it.estimatedCostInr.toDouble() }.toFloat(),
            avgEcoScore = rides.map { it.ecoScore.toDouble() }.average().roundToInt(),
            bestEcoScore = rides.maxOf { it.ecoScore },
            topSpeedKmh = rides.maxOf { it.topSpeedKmh },
            avgSpeedKmh = rides.map { it.avgSpeedKmh.toDouble() }.average().toFloat(),
            totalHarshBrakes = rides.sumOf { it.harshBrakeCount },
            clusterAvgKmpl = cluster,
        )
    }

    /**
     * Fuel spend per calendar month (newest first), joining fuel fills with
     * the distance ridden in the same month for an estimated km/L.
     */
    fun monthlyFuelSummary(
        refills: List<RefillEntity>,
        rides: List<RideSessionEntity>,
    ): List<MonthlyFuelSummary> {
        if (refills.isEmpty() && rides.isEmpty()) return emptyList()
        val monthFmt = SimpleDateFormat("yyyy-MM", Locale.US)
        val byMonth = linkedMapOf<String, Triple<MutableList<RefillEntity>, Float, Int>>()
        fun bucket(key: String) = byMonth.getOrPut(key) { Triple(mutableListOf(), 0f, 0) }
        for (r in refills) {
            val b = bucket(monthFmt.format(Date(r.timestamp)))
            b.first.add(r)
        }
        for (s in rides) {
            val key = monthFmt.format(Date(s.startTimeMs))
            val cur = bucket(key)
            byMonth[key] = Triple(cur.first, cur.second + s.distanceKm, cur.third + s.durationSec)
        }
        return byMonth.entries.sortedByDescending { it.key }.map { (key, v) ->
            val liters = v.first.sumOf { it.liters.toDouble() }.toFloat()
            val cost = v.first.sumOf { it.costInr.toDouble() }.toFloat()
            val km = v.second
            MonthlyFuelSummary(
                monthKey = key,
                fills = v.first.size,
                liters = liters,
                costInr = cost,
                distanceKm = km,
                mileageKmL = if (liters > 0f && km > 0f) km / liters else null,
            )
        }
    }

    /** Human-readable reason a fill-up form cannot be saved yet, or null when valid. */
    fun validateRefillInput(odometerKm: Float?, liters: Float?, costInr: Float?): String? = when {
        odometerKm == null || odometerKm <= 0f || odometerKm.isNaN() ->
            "Enter a valid odometer reading (km)"
        liters == null || liters <= 0f || liters > 10f || liters.isNaN() ->
            "Enter fuel amount between 0.1 and 10 litres"
        costInr == null || costInr < 0f || costInr.isNaN() ->
            "Enter a valid cost (₹)"
        else -> null
    }

    /**
     * Consistency checks over the fill-up log. Shown in the fuel report so a
     * typo is visible instead of silently skewing mileage.
     */
    fun refillWarnings(chronologicalRefills: List<RefillEntity>): List<String> {
        val issues = mutableListOf<String>()
        val sorted = chronologicalRefills.sortedBy { it.timestamp }
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            if (cur.odometerKm <= prev.odometerKm) {
                issues.add("Odometer does not increase between fills on fill #${i} and #${i + 1}")
            }
            if (cur.timestamp == prev.timestamp) {
                issues.add("Two fill-ups share the same timestamp")
            }
        }
        if (sorted.any { it.liters <= 0f }) issues.add("A fill-up has zero or negative litres")
        if (sorted.any { it.liters > TANK_LITERS }) {
            issues.add("A fill-up is larger than the ${String.format(Locale.US, "%.1f", TANK_LITERS)} L tank")
        }
        return issues.distinct()
    }

    /**
     * Rolling 6-refill weighted average (1.0f for full tank, 0.75f for partial >2 bars).
     */
    fun weightedAvgMileage(segments: List<RefillSegmentResult>): Float? {
        val valid = segments.filter { it.segmentMileageKmL != null }.takeLast(6)
        if (valid.isEmpty()) return null
        var num = 0f
        var den = 0f
        for (seg in valid) {
            val w = if (seg.refill.isFullTank) 1.0f else 0.75f
            num += seg.segmentMileageKmL!! * w
            den += w
        }
        return if (den > 0f) num / den else null
    }

    fun estRangeKm(fuelPct: Float, avgMileageKmL: Float): Float =
        currentTankLiters(fuelPct) * avgMileageKmL

    fun projectedRefillKm(fuelPct: Float, avgMileageKmL: Float): Float =
        max(0f, (currentTankLiters(fuelPct) - RESERVE_LITERS) * avgMileageKmL)

    fun co2SavedKg(weeklyKm: Float, avgMileageKmL: Float): Float {
        if (weeklyKm <= 0f || avgMileageKmL <= 38.0f) return 0f
        return ((weeklyKm / 38.0f) - (weeklyKm / avgMileageKmL)) * 2.31f
    }

    fun predictService(currentOdoKm: Float, avgDailyKm30d: Float): ServicePrediction {
        val odo = currentOdoKm.toInt().coerceAtLeast(0)
        val (milestone, label) = when {
            odo < 750 -> 750 to "1st Free Service"
            odo < 6000 -> 6000 to "2nd Free Service"
            odo < 12000 -> 12000 to "3rd Free Service"
            else -> {
                val next = ((odo / 6000) + 1) * 6000
                next to "Periodic Service"
            }
        }
        val rem = (milestone - odo).coerceAtLeast(0)
        val days = (rem / max(10f, avgDailyKm30d)).roundToInt()
        return ServicePrediction(milestone, rem, days, label)
    }

    fun computeEcoScore(
        ecoPct: Float,
        smoothAccelPct: Float,
        powerPct: Float,
        harshBrakeCount: Int
    ): Pair<Int, String> {
        val raw = 0.45f * ecoPct +
            0.30f * smoothAccelPct +
            0.15f * (100f - powerPct) +
            0.10f * max(0f, 100f - 5f * harshBrakeCount)
        val score = raw.roundToInt().coerceIn(0, 100)
        val label = when {
            score >= 85 -> "Excellent Riding Profile"
            score >= 70 -> "Balanced Commuter"
            else -> "Spirited / Power Heavy"
        }
        return score to label
    }
}

class BehaviorSampler {
    private var totalSamples = 0
    private var idleSamples = 0
    private var isgSec = 0
    private var ecoSamples = 0
    private var cruiseSamples = 0
    private var powerSamples = 0
    private var topSpeed = 0
    private var speedSum = 0f

    private var prevSpeedKmh: Float? = null
    private var lastHarshBrakeMs: Long = -10_000L
    private var harshBrakes = 0
    private var posAccelSamples = 0
    private var smoothAccelSamples = 0

    fun reset() {
        totalSamples = 0
        idleSamples = 0
        isgSec = 0
        ecoSamples = 0
        cruiseSamples = 0
        powerSamples = 0
        topSpeed = 0
        speedSum = 0f
        prevSpeedKmh = null
        lastHarshBrakeMs = -10_000L
        harshBrakes = 0
        posAccelSamples = 0
        smoothAccelSamples = 0
    }

    fun onTick(speedKmh: Float, isgActive: Boolean, nowMs: Long) {
        totalSamples++
        val spd = speedKmh.coerceAtLeast(0f)
        if (spd.roundToInt() > topSpeed) topSpeed = spd.roundToInt()
        speedSum += spd

        when {
            spd < 1f -> {
                idleSamples++
                if (isgActive) isgSec++
            }
            spd <= 50f -> ecoSamples++
            spd <= 65f -> cruiseSamples++
            else -> powerSamples++
        }

        prevSpeedKmh?.let { prev ->
            val accelMs2 = (spd - prev) / 3.6f
            if (accelMs2 < -2.8f && (nowMs - lastHarshBrakeMs) >= 3_000L) {
                harshBrakes++
                lastHarshBrakeMs = nowMs
            }
            if (accelMs2 > 0f) {
                posAccelSamples++
                if (accelMs2 <= 1.8f) smoothAccelSamples++
            }
        }
        prevSpeedKmh = spd
    }

    fun snapshot(): BehaviorStats {
        val n = max(1, totalSamples).toFloat()
        val ecoPct = (ecoSamples / n) * 100f
        val cruisePct = (cruiseSamples / n) * 100f
        val powerPct = (powerSamples / n) * 100f
        val idlePct = (idleSamples / n) * 100f
        val smoothPct = if (posAccelSamples > 0) (smoothAccelSamples.toFloat() / posAccelSamples) * 100f else 100f
        val (score, label) = AnalyticsCalculator.computeEcoScore(ecoPct, smoothPct, powerPct, harshBrakes)
        return BehaviorStats(
            topSpeedKmh = topSpeed,
            avgSpeedKmh = speedSum / n,
            ecoPct = ecoPct,
            cruisePct = cruisePct,
            powerPct = powerPct,
            idlePct = idlePct,
            isgActiveSec = isgSec,
            harshBrakeCount = harshBrakes,
            smoothAccelPct = smoothPct,
            ecoScore = score,
            profileLabel = label
        )
    }
}
