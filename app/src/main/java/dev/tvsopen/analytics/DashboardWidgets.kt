package dev.tvsopen.analytics

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

private val DashBg = Color(0xFF1A1D24)
private val DashSub = Color(0xFF222630)
private val DashBorder = Color(0xFF2A2F3A)
private val DashBlue = Color(0xFF0A66FF)
private val DashGreen = Color(0xFF22C55E)
private val DashOrange = Color(0xFFF59E0B)
private val DashRed = Color(0xFFEF4444)
private val DashMuted = Color(0xFF9CA3AF)
private val DashDeep = Color(0xFF141820)

private fun zoneColor(speedKmh: Float): Color = when {
    speedKmh <= 50f -> DashGreen
    speedKmh <= 65f -> DashBlue
    else -> DashOrange
}

private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
        Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
        Math.sin(dLon / 2) * Math.sin(dLon / 2)
    return 2 * r * Math.asin(min(1.0, Math.sqrt(a)))
}

/** Smooths and draws the ride's speed-over-time line with zone colors and harsh-brake dots. */
@Composable
fun SpeedTimelineChart(waypoints: List<RideWaypointEntity>, modifier: Modifier = Modifier) {
    if (waypoints.size < 2) return
    val startMs = waypoints.first().timestampMs
    val endMs = waypoints.last().timestampMs
    val spanMs = max(1L, endMs - startMs)
    val maxSpeed = max(10f, waypoints.maxOf { it.speedKmh }.coerceAtLeast(1f))
    val totalMin = (spanMs / 60000L).toInt()
    val totalSec = ((spanMs / 1000L) % 60L).toInt()

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = DashBg,
        border = BorderStroke(1.dp, DashBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Speed Timeline", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text("${waypoints.size} GPS samples • every ~3s", color = DashMuted, fontSize = 11.sp)
                }
                Surface(shape = RoundedCornerShape(8.dp), color = DashGreen.copy(alpha = 0.16f)) {
                    Text(
                        "Max ${maxSpeed.toInt()} km/h",
                        color = DashGreen,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Canvas(Modifier.fillMaxWidth().height(130.dp)) {
                val pad = 8.dp.toPx()
                val w = size.width - 2 * pad
                val h = size.height - 2 * pad
                // Horizontal speed grid lines (25 / 50 / 75 / 100 %)
                for (i in 1..3) {
                    val y = pad + h * (i / 4f)
                    drawLine(DashBorder, Offset(pad, y), Offset(size.width - pad, y), strokeWidth = 1.dp.toPx())
                }
                val pts = waypoints.map { wp ->
                    val x = pad + ((wp.timestampMs - startMs).toFloat() / spanMs.toFloat()) * w
                    val y = pad + h - (wp.speedKmh / maxSpeed).coerceIn(0f, 1f) * h
                    Offset(x, y)
                }
                // Area fill under the speed curve
                val fill = Path().apply {
                    moveTo(pts.first().x, pad + h)
                    pts.forEach { lineTo(it.x, it.y) }
                    lineTo(pts.last().x, pad + h)
                    close()
                }
                drawPath(
                    fill,
                    brush = Brush.verticalGradient(listOf(DashGreen.copy(alpha = 0.35f), Color.Transparent)),
                )
                // Colored speed segments
                for (i in 1 until pts.size) {
                    drawLine(
                        color = zoneColor(waypoints[i].speedKmh),
                        start = pts[i - 1],
                        end = pts[i],
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                // Harsh brake markers
                waypoints.forEachIndexed { i, wp ->
                    if (wp.isHarshBrake) drawCircle(DashRed, radius = 4.dp.toPx(), center = pts[i])
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("0:00", color = DashMuted, fontSize = 10.sp)
                Text("${totalMin}m ${totalSec}s ride", color = DashMuted, fontSize = 10.sp)
                Text("${waypoints.size} pts", color = DashMuted, fontSize = 10.sp)
            }
        }
    }
}

/** Buckets the ride into 1-minute slices: avg speed, top speed and distance per minute. */
@Composable
fun PerMinuteSplitCard(waypoints: List<RideWaypointEntity>, modifier: Modifier = Modifier) {
    if (waypoints.size < 2) return
    val startMs = waypoints.first().timestampMs
    val maxAvg = 10f
    val buckets = mutableListOf<MinuteBucket>()
    val groups = waypoints.groupBy { ((it.timestampMs - startMs) / 60_000L).toInt() }
    for (m in groups.keys.sorted()) {
        val list = groups[m] ?: continue
        val avg = list.map { it.speedKmh }.average().toFloat()
        val top = list.maxOf { it.speedKmh }
        var distM = 0.0
        for (i in 1 until list.size) {
            distM += haversineMeters(list[i - 1].latitude, list[i - 1].longitude, list[i].latitude, list[i].longitude)
        }
        buckets.add(MinuteBucket(m, avg, top, distM / 1000.0, list.size))
    }
    val peakAvg = max(maxAvg, buckets.maxOfOrNull { it.avgSpeedKmh } ?: 10f)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = DashBg,
        border = BorderStroke(1.dp, DashBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Per-Minute Analysis", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text("Every minute of the ride: average speed, peak speed and distance", color = DashMuted, fontSize = 11.sp)
            buckets.take(30).forEach { b ->
                val frac = (b.avgSpeedKmh / peakAvg).coerceIn(0.04f, 1f)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        String.format(Locale.US, "%02d:%02d", b.minuteIndex, 0),
                        color = DashMuted,
                        fontSize = 10.sp,
                        modifier = Modifier.width(34.dp),
                    )
                    Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(DashSub)) {
                        Box(
                            Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(5.dp))
                                .background(Brush.horizontalGradient(listOf(DashBlue, zoneColor(b.avgSpeedKmh))))
                        )
                    }
                    Text(
                        String.format(Locale.US, "%.0f km/h • %.2f km", b.avgSpeedKmh, b.distanceKm),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.width(112.dp),
                    )
                }
            }
            if (buckets.size > 30) {
                Text("… ${buckets.size - 30} more minutes", color = DashMuted, fontSize = 10.sp)
            }
        }
    }
}

private data class MinuteBucket(
    val minuteIndex: Int,
    val avgSpeedKmh: Float,
    val topSpeedKmh: Float,
    val distanceKm: Double,
    val samples: Int,
)

/** Speed zone histogram (0–20, 21–40, 41–60, 60+) computed from GPS samples. */
@Composable
fun SpeedHistogramCard(waypoints: List<RideWaypointEntity>, modifier: Modifier = Modifier) {
    if (waypoints.isEmpty()) return
    val bins = listOf(0f to 20f, 20f to 40f, 40f to 60f, 60f to 999f)
    val labels = listOf("0–20", "21–40", "41–60", "60+")
    val counts = bins.map { (lo, hi) -> waypoints.count { it.speedKmh > lo && it.speedKmh <= hi } }
    val total = max(1, waypoints.size)
    val peak = max(1, counts.maxOrNull() ?: 1)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = DashBg,
        border = BorderStroke(1.dp, DashBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Speed Distribution", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Row(
                Modifier.fillMaxWidth().height(110.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                counts.forEachIndexed { i, c ->
                    val frac = (c.toFloat() / peak).coerceIn(0.03f, 1f)
                    Column(
                        Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Text("${(c * 100 / total)}%", color = DashMuted, fontSize = 10.sp)
                        Spacer(Modifier.height(2.dp))
                        Box(
                            Modifier.fillMaxWidth().height((78 * frac).dp)
                                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                .background(
                                    when (i) {
                                        0 -> DashGreen
                                        1 -> DashGreen
                                        2 -> DashBlue
                                        else -> DashOrange
                                    }
                                )
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(labels[i], color = Color.White, fontSize = 10.sp)
                        Text("km/h", color = DashMuted, fontSize = 8.sp)
                    }
                }
            }
        }
    }
}

data class RideInsight(val label: String, val value: String, val note: String)

/** Derived "fun facts" for one ride from its session + GPS waypoints. */
fun computeRideInsights(ride: RideSessionEntity, waypoints: List<RideWaypointEntity>): List<RideInsight> {
    val out = mutableListOf<RideInsight>()
    val timeFmt = SimpleDateFormat("HH:mm", Locale.US)

    // Top speed moment
    val fastest = waypoints.maxByOrNull { it.speedKmh }
    if (fastest != null && fastest.speedKmh > 1f) {
        out.add(
            RideInsight(
                "Top Speed Moment",
                "${fastest.speedKmh.toInt()} km/h",
                "reached at ${timeFmt.format(Date(fastest.timestampMs))}",
            )
        )
    }

    // Stops and longest moving stretch
    var stops = 0
    var wasMoving = false
    var streakStart = 0L
    var longestStreakMs = 0L
    waypoints.forEachIndexed { idx, wp ->
        val moving = wp.speedKmh > 1f
        if (moving && !wasMoving) {
            streakStart = wp.timestampMs
            wasMoving = true
        } else if (!moving && wasMoving) {
            longestStreakMs = max(longestStreakMs, wp.timestampMs - streakStart)
            wasMoving = false
            stops++
        }
        if (idx == waypoints.lastIndex && wasMoving) {
            longestStreakMs = max(longestStreakMs, wp.timestampMs - streakStart)
        }
    }
    if (waypoints.isNotEmpty()) {
        out.add(
            RideInsight(
                "Traffic Stops",
                "$stops",
                if (stops == 0) "non-stop ride!" else "longest run ${formatDuration(longestStreakMs / 1000L)}",
            )
        )
    }

    // Share of time in Eco zone
    if (waypoints.isNotEmpty()) {
        val ecoCount = waypoints.count { it.speedKmh in 1f..50f }
        val movingCount = waypoints.count { it.speedKmh > 1f }
        if (movingCount > 0) {
            val pct = (ecoCount * 100 / movingCount)
            out.add(RideInsight("Eco Zone Share", "$pct%", "of moving time at 1–50 km/h"))
        }
    }

    // Fuel economy of this ride
    if (ride.estimatedFuelLiters > 0.005f && ride.distanceKm > 0.05f) {
        val kmpl = ride.distanceKm / ride.estimatedFuelLiters
        out.add(
            RideInsight(
                "Ride Efficiency",
                String.format(Locale.US, "%.1f km/L", kmpl),
                String.format(Locale.US, "₹%.1f for this ride", ride.estimatedCostInr),
            )
        )
    }

    // Cost per km
    if (ride.distanceKm > 0.05f && ride.estimatedCostInr > 0f) {
        out.add(
            RideInsight(
                "Cost / km",
                String.format(Locale.US, "₹%.2f", ride.estimatedCostInr / ride.distanceKm),
                "at ₹102/L fuel",
            )
        )
    }

    // Moving average speed
    if (ride.movingSec > 0) {
        val movingAvg = ride.distanceKm / (ride.movingSec / 3600f)
        out.add(
            RideInsight(
                "Moving Average",
                String.format(Locale.US, "%.1f km/h", movingAvg),
                "excludes idle time",
            )
        )
    }

    // CO2 saved vs a 38 km/L car-ish baseline (same helper as dashboard)
    val co2 = AnalyticsCalculator.co2SavedKg(ride.distanceKm, 48f)
    if (co2 > 0f) {
        out.add(
            RideInsight(
                "CO₂ Saved",
                String.format(Locale.US, "%.2f kg", co2),
                "vs a 38 km/L vehicle",
            )
        )
    }

    // Smoothness grade
    out.add(
        RideInsight(
            "Smoothness",
            "${ride.smoothAccelPct.toInt()}%",
            when {
                ride.smoothAccelPct >= 90f -> "silk-smooth throttle control"
                ride.smoothAccelPct >= 75f -> "mostly smooth, a few surges"
                else -> "aggressive acceleration detected"
            },
        )
    )

    return out
}

private fun formatDuration(totalSec: Long): String {
    val m = totalSec / 60
    val s = totalSec % 60
    return if (m > 0) "${m}m ${s}s" else "${s}s"
}

@Composable
fun RideInsightsCard(ride: RideSessionEntity, waypoints: List<RideWaypointEntity>, modifier: Modifier = Modifier) {
    val insights = remember(ride.id, waypoints.size) { computeRideInsights(ride, waypoints) }
    if (insights.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = DashBg,
        border = BorderStroke(1.dp, DashBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ride Insights", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text("Auto-analyzed highlights from this ride's data", color = DashMuted, fontSize = 11.sp)
            insights.forEach { item ->
                Surface(shape = RoundedCornerShape(10.dp), color = DashDeep, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.label, color = DashMuted, fontSize = 11.sp)
                            Text(item.note, color = DashMuted.copy(alpha = 0.75f), fontSize = 10.sp)
                        }
                        Text(item.value, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

/** Collective all-time dashboard: totals, weekday heatmap and personal records. */
@Composable
fun AllTimeDashboardCard(rides: List<RideSessionEntity>, modifier: Modifier = Modifier) {
    if (rides.isEmpty()) return
    val totalKm = rides.sumOf { it.distanceKm.toDouble() }.toFloat()
    val totalMovingSec = rides.sumOf { it.movingSec }
    val totalIdleSec = rides.sumOf { it.idleSec }
    val totalFuel = rides.sumOf { it.estimatedFuelLiters.toDouble() }.toFloat()
    val totalCost = rides.sumOf { it.estimatedCostInr.toDouble() }.toFloat()
    val avgEco = rides.map { it.ecoScore }.average().toInt()
    val totalHarsh = rides.sumOf { it.harshBrakeCount }
    val avgDist = totalKm / rides.size
    val avgDurMin = rides.map { it.durationSec }.average() / 60.0
    val co2 = AnalyticsCalculator.co2SavedKg(totalKm, 48f)
    val avgSpeedAll = if (totalMovingSec > 0) totalKm / (totalMovingSec / 3600f) else 0f

    val topSpeedRide = rides.maxByOrNull { it.topSpeedKmh }
    val longestRide = rides.maxByOrNull { it.distanceKm }
    val bestEcoRide = rides.maxByOrNull { it.ecoScore }

    // Weekday heatmap (Mon..Sun)
    val weekdayKm = FloatArray(7)
    val cal = Calendar.getInstance()
    rides.forEach { r ->
        cal.timeInMillis = r.startTimeMs
        val idx = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Mon=0 .. Sun=6
        weekdayKm[idx] += r.distanceKm
    }
    val maxDayKm = max(1f, weekdayKm.maxOrNull() ?: 1f)
    val dayLabels = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    val fmt = SimpleDateFormat("dd MMM", Locale.US)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = DashBg,
        border = BorderStroke(1.dp, DashBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("All-Time Dashboard", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("${rides.size} rides • ${String.format(Locale.US, "%.1f", totalKm)} km total", color = DashMuted, fontSize = 11.sp)
                }
                Surface(shape = RoundedCornerShape(8.dp), color = DashGreen.copy(alpha = 0.16f)) {
                    Text(
                        "Avg Eco $avgEco",
                        color = DashGreen,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            // Totals grid
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DashStat(Modifier.weight(1f), "Total Time", formatDuration((totalMovingSec + totalIdleSec).toLong()), "moving ${formatDuration(totalMovingSec.toLong())}")
                DashStat(Modifier.weight(1f), "Fuel Burned", String.format(Locale.US, "%.2f L", totalFuel), "≈ ₹${totalCost.toInt()}")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DashStat(Modifier.weight(1f), "Avg / Ride", String.format(Locale.US, "%.1f km", avgDist), String.format(Locale.US, "%.0f min", avgDurMin))
                DashStat(Modifier.weight(1f), "Avg Moving Speed", String.format(Locale.US, "%.1f km/h", avgSpeedAll), "$totalHarsh harsh brakes")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DashStat(Modifier.weight(1f), "CO₂ Saved", String.format(Locale.US, "%.2f kg", co2), "vs 38 km/L car")
                DashStat(Modifier.weight(1f), "Cost / km", if (totalKm > 0.05f) String.format(Locale.US, "₹%.2f", totalCost / totalKm) else "—", "all rides")
            }

            // Weekday heatmap
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Distance by Day of Week", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                    weekdayKm.forEachIndexed { i, km ->
                        val frac = (km / maxDayKm).coerceIn(0.05f, 1f)
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (km > 0f) "${km.toInt()}" else "–", color = DashMuted, fontSize = 9.sp)
                            Spacer(Modifier.height(2.dp))
                            Box(
                                Modifier.fillMaxWidth().height((48 * frac).dp)
                                    .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                    .background(if (km >= maxDayKm * 0.75f) DashGreen else DashBlue)
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(dayLabels[i], color = Color.White, fontSize = 10.sp)
                        }
                    }
                }
            }

            // Records
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Personal Records", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                topSpeedRide?.let {
                    RecordRow("Top Speed", "${it.topSpeedKmh} km/h", fmt.format(Date(it.startTimeMs)))
                }
                longestRide?.let {
                    RecordRow("Longest Ride", String.format(Locale.US, "%.1f km", it.distanceKm), "${fmt.format(Date(it.startTimeMs))} • ${it.durationSec / 60} min")
                }
                bestEcoRide?.let {
                    RecordRow("Best Eco Score", "${it.ecoScore} / 100", fmt.format(Date(it.startTimeMs)))
                }
            }
        }
    }
}

@Composable
private fun DashStat(modifier: Modifier, label: String, value: String, sub: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = DashSub, modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(label, color = DashMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text(value, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = DashMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RecordRow(label: String, value: String, note: String) {
    Surface(shape = RoundedCornerShape(10.dp), color = DashDeep, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, color = DashMuted, fontSize = 11.sp)
                Text(note, color = DashMuted.copy(alpha = 0.75f), fontSize = 10.sp)
            }
            Text(value, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
}
