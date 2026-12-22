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
    /** True when both fills were full tanks, so the result uses pump litres only. */
    val isExact: Boolean = false,
)

/** One suggestion shown in the Fuel report, built from logged rides/fills. */
data class RideSuggestion(
    val title: String,
    val detail: String,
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

    /** Segments below these are too noisy to call a mileage figure. */
    const val MIN_SEGMENT_KM = 30f
    const val MIN_SEGMENT_FUEL_L = 0.8f

    fun currentTankLiters(fuelPct: Float): Float =
        TANK_LITERS * (fuelPct.coerceIn(0f, 100f) / 100f)

    /**
     * Computes segment mileage across every consecutive pair of refills.
     * Expects [chronologicalRefills] sorted oldest -> newest.
     *
     * Two methods, in order of accuracy:
     * 1. **Tank-to-tank (exact):** when both the previous and the current
     *    fill are full tanks, the litres added at the current fill are
     *    exactly the litres burned over that distance. Pump litres only,
     *    no gauge error.
     * 2. **Gauge estimate:** otherwise the fuel burned is the litres added
     *    at the previous fill plus the drop in gauge bars since (six-bar
     *    gauge, 5.1 L tank). Approximate — one bar is ~0.85 L.
     *
     * Segments under [MIN_SEGMENT_KM] or [MIN_SEGMENT_FUEL_L] are ignored
     * because small top-up amounts are dominated by pump/rounding noise.
     */
    fun computeSegments(chronologicalRefills: List<RefillEntity>): List<RefillSegmentResult> {
        if (chronologicalRefills.isEmpty()) return emptyList()
        val out = mutableListOf<RefillSegmentResult>()
        out.add(RefillSegmentResult(chronologicalRefills.first(), null, true))
        for (i in 1 until chronologicalRefills.size) {
            val prev = chronologicalRefills[i - 1]
            val curr = chronologicalRefills[i]
            val dist = curr.odometerKm - prev.odometerKm
            val canBeExact = prev.isFullTank && curr.isFullTank && curr.liters > 0f
            val barDiff = (prev.preFillBars - curr.preFillBars).toFloat()
            val levelAdjust = TANK_LITERS * (barDiff / Telemetry.FUEL_BAR_MAX.toFloat())
            val fuelConsumed = if (canBeExact) curr.liters else prev.liters + levelAdjust
            val enoughData = dist >= MIN_SEGMENT_KM && fuelConsumed >= MIN_SEGMENT_FUEL_L
            val kmpl = if (fuelConsumed > 0.05f && dist > 0f) dist / fuelConsumed else -1f
            val valid = enoughData && kmpl in 15.0f..85.0f
            out.add(
                RefillSegmentResult(
                    refill = curr,
                    segmentMileageKmL = if (valid) kmpl else null,
                    isPendingCalibration = !valid,
                    distanceKm = if (dist > 0f) dist else null,
                    fuelConsumedLiters = if (fuelConsumed > 0.05f) fuelConsumed else null,
                    costPerKm = if (valid && dist > 0f) curr.costInr / dist else null,
                    isExact = canBeExact && valid,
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
     * Rolling 6-refill weighted average (1.0f for full tank, 0.75f for partial).
     * Exact tank-to-tank segments win over gauge estimates when any exist, so
     * the headline number is the accurate one as soon as two full fills are
     * logged.
     */
    fun weightedAvgMileage(segments: List<RefillSegmentResult>): Float? {
        val valid = segments.filter { it.segmentMileageKmL != null }.takeLast(6)
        if (valid.isEmpty()) return null
        val exact = valid.filter { it.isExact }
        val pool = if (exact.isNotEmpty()) exact else valid
        var num = 0f
        var den = 0f
        for (seg in pool) {
            val w = if (seg.refill.isFullTank) 1.0f else 0.75f
            num += seg.segmentMileageKmL!! * w
            den += w
        }
        return if (den > 0f) num / den else null
    }

    /** True when the headline mileage is backed by exact full-to-full fills. */
    fun hasExactMileage(segments: List<RefillSegmentResult>): Boolean =
        segments.any { it.isExact && it.segmentMileageKmL != null }

    /**
     * Plain-language suggestions built from what the app actually recorded:
     * fill segments, ride behaviour stats and the cluster economy. Returns an
     * empty list only when there is nothing at all logged yet.
     */
    fun mileageSuggestions(
        segments: List<RefillSegmentResult>,
        rides: List<RideSessionEntity>,
        clusterAvgKmpl: Int?,
    ): List<RideSuggestion> {
        val out = mutableListOf<RideSuggestion>()
        val valid = segments.filter { it.segmentMileageKmL != null }
        val exact = valid.filter { it.isExact }
        val avg = weightedAvgMileage(segments)

        if (valid.isEmpty()) {
            out.add(
                RideSuggestion(
                    "Get an exact mileage number",
                    "Fill the tank to full, mark \"Full Tank\" and save the odometer. " +
                        "After riding, fill to full again and enter the pump litres — " +
                        "that gives exact km/L with no gauge guesswork.",
                )
            )
        } else if (exact.isEmpty()) {
            out.add(
                RideSuggestion(
                    "Make your mileage exact",
                    "Your $avg km/L is estimated from the six-bar gauge (~0.85 L per bar). " +
                        "Log two full-tank fills in a row and the app will switch to exact pump litres.",
                )
            )
        }

        if (valid.size >= 2) {
            val best = valid.maxOf { it.segmentMileageKmL!! }
            val worst = valid.minOf { it.segmentMileageKmL!! }
            if (best - worst >= 4f) {
                out.add(
                    RideSuggestion(
                        "Your fills vary by ${(best - worst).toInt()} km/L",
                        "Best fill ${String.format(Locale.US, "%.1f", best)} km/L, worst " +
                            "${String.format(Locale.US, "%.1f", worst)} km/L across ${valid.size} fills. " +
                            "That gap is usually riding style (speed, hard braking), tyre pressure or short cold trips.",
                    )
                )
            }
        }

        if (clusterAvgKmpl != null && avg != null) {
            val diff = clusterAvgKmpl - avg
            if (diff > 2f) {
                out.add(
                    RideSuggestion(
                        "Cluster reads ${diff.toInt()} km/L higher than real",
                        "The cluster shows $clusterAvgKmpl km/L, your fill-ups show " +
                            "${String.format(Locale.US, "%.1f", avg)} km/L. Use the fill-up figure for range planning.",
                    )
                )
            } else if (diff < -2f) {
                out.add(
                    RideSuggestion(
                        "Your real mileage beats the cluster",
                        "Fill-ups show ${String.format(Locale.US, "%.1f", avg)} km/L vs cluster $clusterAvgKmpl km/L. Good — keep doing what you are doing.",
                    )
                )
            }
        }

        if (rides.isNotEmpty()) {
            // Newest 10 rides, regardless of the order the caller passed.
            val recent = rides.sortedByDescending { it.startTimeMs }.take(10)
            val n = recent.size
            val powerPct = (recent.sumOf { it.powerPct.toDouble() } / n).toFloat()
            val ecoPct = (recent.sumOf { it.ecoPct.toDouble() } / n).toFloat()
            val smoothPct = (recent.sumOf { it.smoothAccelPct.toDouble() } / n).toFloat()
            val harshPerRide = recent.sumOf { it.harshBrakeCount }.toFloat() / n
            val idleSec = recent.sumOf { it.idleSec.toDouble() }
            val totalSec = recent.sumOf { it.durationSec.toDouble() }.coerceAtLeast(1.0)
            val isgSec = recent.sumOf { it.isgActiveSec.toDouble() }
            val idleShare = (idleSec / totalSec * 100.0).toFloat()
            val avgTripKm = (recent.sumOf { it.distanceKm.toDouble() } / n).toFloat()
            val isgShareOfIdle = if (idleSec > 0.0) (isgSec / idleSec * 100.0).toFloat() else 0f

            if (powerPct > 25f) {
                out.add(
                    RideSuggestion(
                        "You spend ${powerPct.toInt()}% of ride time above 65 km/h",
                        "That is the Power zone where fuel burns fastest. Holding 35–50 km/h " +
                            "(Eco zone, ${ecoPct.toInt()}% of your riding) is where long mileage comes from.",
                    )
                )
            }
            if (harshPerRide >= 1.5f) {
                out.add(
                    RideSuggestion(
                        "Slow down earlier before braking",
                        "${String.format(Locale.US, "%.1f", harshPerRide)} harsh brakes per ride across the last $n rides. " +
                            "Each hard brake is wasted momentum and forces a harder throttle reopen.",
                    )
                )
            }
            if (smoothPct < 80f) {
                out.add(
                    RideSuggestion(
                        "Ease the throttle on starts",
                        "Only ${smoothPct.toInt()}% of your accelerations were smooth (last $n rides). " +
                            "Rolling on gently from stops is the single easiest mileage gain.",
                    )
                )
            }
            if (idleShare > 15f && isgShareOfIdle < 60f) {
                out.add(
                    RideSuggestion(
                        "Enable IntelliGo (ISG) at signals",
                        "You idle ${idleShare.toInt()}% of ride time, and ISG covers only ${isgShareOfIdle.toInt()}% of that idle. " +
                            "Engine-off at stops saves fuel on every red light.",
                    )
                )
            }
            if (avgTripKm < 4f) {
                out.add(
                    RideSuggestion(
                        "Short trips keep mileage lower",
                        "Your average trip is ${String.format(Locale.US, "%.1f", avgTripKm)} km. " +
                            "The engine runs cold for a larger share of short rides; longer runs show the true mileage.",
                    )
                )
            }
            if (powerPct <= 25f && harshPerRide < 1.5f && smoothPct >= 80f && idleShare <= 15f) {
                out.add(
                    RideSuggestion(
                        "Riding style looks efficient",
                        "${ecoPct.toInt()}% Eco-zone time, ${smoothPct.toInt()}% smooth acceleration and " +
                            "${String.format(Locale.US, "%.1f", harshPerRide)} harsh brakes per ride. Keep tyre pressure checked and you are near the best this scooter gives.",
                    )
                )
            }
        }

        return out.take(5)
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
