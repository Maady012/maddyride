package dev.tvsopen.analytics

import kotlin.math.max
import kotlin.math.roundToInt

data class RefillSegmentResult(
    val refill: RefillEntity,
    val segmentMileageKmL: Float?,
    val isPendingCalibration: Boolean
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
    const val TANK_LITERS = 5.0f
    const val RESERVE_LITERS = 0.8f

    fun currentTankLiters(fuelPct: Float): Float =
        TANK_LITERS * (fuelPct.coerceIn(0f, 100f) / 100f)

    /**
     * Computes segment mileage across every consecutive pair of refills (partial >2 bars or full).
     * Expects [chronologicalRefills] sorted oldest -> newest.
     */
    fun computeSegments(chronologicalRefills: List<RefillEntity>): List<RefillSegmentResult> {
        if (chronologicalRefills.isEmpty()) return emptyList()
        val out = mutableListOf<RefillSegmentResult>()
        out.add(RefillSegmentResult(chronologicalRefills.first(), null, true))
        for (i in 1 until chronologicalRefills.size) {
            val prev = chronologicalRefills[i - 1]
            val curr = chronologicalRefills[i]
            val fuelConsumed = prev.liters + (TANK_LITERS * ((prev.preFillPct - curr.preFillPct) / 100f))
            val dist = curr.odometerKm - prev.odometerKm
            val kmpl = if (fuelConsumed > 0.05f && dist > 0f) dist / fuelConsumed else -1f
            val valid = kmpl in 15.0f..85.0f
            out.add(RefillSegmentResult(curr, if (valid) kmpl else null, !valid))
        }
        return out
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
