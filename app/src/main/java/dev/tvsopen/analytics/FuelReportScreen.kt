package dev.tvsopen.analytics

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tvsopen.prefs.RidePrefs
import dev.tvsopen.session.Session
import dev.tvsopen.session.Telemetry
import dev.tvsopen.session.formatLastUpdated
import dev.tvsopen.transport.ConnectionState
import dev.tvsopen.ui.rememberNowTick
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val ReportBg = Color(0xFF0D0F12)
private val ReportCard = Color(0xFF1A1D24)
private val ReportSub = Color(0xFF222630)
private val ReportBorder = Color(0xFF2A2F3A)
private val ReportBlue = Color(0xFF0A66FF)
private val ReportGreen = Color(0xFF22C55E)
private val ReportOrange = Color(0xFFF59E0B)
private val ReportRed = Color(0xFFEF4444)
private val ReportMuted = Color(0xFF9CA3AF)

private fun fmt1(v: Float): String = String.format(Locale.US, "%.1f", v)
private fun fmt2(v: Float): String = String.format(Locale.US, "%.2f", v)
private fun trimNum(v: Float): String =
    if (v == v.toInt().toFloat()) v.toInt().toString() else fmt1(v)

/**
 * Detailed fuel and performance report, opened by tapping the Fuel & Tank
 * card on Analytics.
 *
 * Every number is derived from the fill-up log, ride sessions and the last
 * cluster snapshot (which is restored offline), and every previously logged
 * fill-up can be edited or deleted from here.
 */
@Composable
fun FuelReportScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AnalyticsDatabase.get(ctx) }
    val dao = remember { db.dao() }

    val telemetry by Session.telemetry.collectAsStateWithLifecycle()
    val connection by Session.connection.collectAsStateWithLifecycle()
    val connected = connection.state == ConnectionState.CONNECTED
    val nowMs = rememberNowTick()
    val live = connected && telemetry.isFresh(nowMs)

    val refills by dao.observeAllRefills().collectAsState(initial = emptyList())
    val allRides by dao.observeAllRides().collectAsState(initial = emptyList())

    var sheetOpen by remember { mutableStateOf(false) }
    var sheetExisting by remember { mutableStateOf<RefillEntity?>(null) }
    var pendingDelete by remember { mutableStateOf<RefillEntity?>(null) }

    val chronoRefills = remember(refills) { refills.sortedBy { it.timestamp } }
    val segments = remember(chronoRefills) { AnalyticsCalculator.computeSegments(chronoRefills) }
    val segmentById = remember(segments) { segments.associateBy { it.refill.id } }
    val avgMileage = remember(segments) { AnalyticsCalculator.weightedAvgMileage(segments) }
    val clusterAvg = telemetry.avgEconomyKmpl?.toFloat()
    // Real fill-up mileage first, then the cluster's own figure. With neither,
    // range tiles show "—" rather than a made-up default km/L.
    val effMileage: Float? = avgMileage ?: clusterAvg

    val fuelBars = telemetry.fuelBars
    val hasFuel = fuelBars?.let { it in 0..Telemetry.FUEL_BAR_MAX } == true
    val usableBars = if (hasFuel) fuelBars!! else 0
    val fuelPct = if (hasFuel) usableBars.toFloat() / Telemetry.FUEL_BAR_MAX * 100f else 0f
    val tankLiters = AnalyticsCalculator.currentTankLiters(fuelPct)
    val estRange = effMileage?.let { AnalyticsCalculator.estRangeKm(fuelPct, it).toInt() }
    val projRefill = effMileage?.let { AnalyticsCalculator.projectedRefillKm(fuelPct, it).toInt() }
    val fullTankRange = effMileage?.let { (AnalyticsCalculator.TANK_LITERS * it).toInt() }

    val validSegments = segments.filter { it.segmentMileageKmL != null }
    val bestKmL = validSegments.maxOfOrNull { it.segmentMileageKmL!! }
    val worstKmL = validSegments.minOfOrNull { it.segmentMileageKmL!! }
    val exactMileage = remember(segments) { AnalyticsCalculator.hasExactMileage(segments) }
    val suggestions = remember(segments, allRides, telemetry.avgEconomyKmpl) {
        AnalyticsCalculator.mileageSuggestions(segments, allRides, telemetry.avgEconomyKmpl)
    }

    val totalLiters = refills.sumOf { it.liters.toDouble() }.toFloat()
    val totalCost = refills.sumOf { it.costInr.toDouble() }.toFloat()
    val avgPrice = if (totalLiters > 0f) totalCost / totalLiters else 0f
    // Only the fuel bought after the first fill was burned over the tracked
    // distance; the first fill just topped the tank up for that span.
    val (trackedKm, burnedCost) = remember(chronoRefills) { AnalyticsCalculator.trackedBurn(chronoRefills) }
    val costPerKm = if (trackedKm > 0f) burnedCost / trackedKm else 0f

    val perf = remember(allRides) { AnalyticsCalculator.performanceSummary(allRides) }
    val monthly = remember(refills, allRides) {
        AnalyticsCalculator.monthlyFuelSummary(refills, allRides)
    }
    val warnings = remember(chronoRefills) { AnalyticsCalculator.refillWarnings(chronoRefills) }
    val fallbackOdo = telemetry.odometerKm?.toFloat()
        ?: RidePrefs.load(ctx).lastOdometerKm.takeIf { it > 0f }
        ?: allRides.firstOrNull()?.endOdometerKm
        ?: chronoRefills.lastOrNull()?.odometerKm
        ?: 0f

    Column(
        Modifier
            .fillMaxSize()
            .background(ReportBg)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White,
                )
            }
            Column(Modifier.weight(1f)) {
                Text("Fuel & Performance", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        connected -> "Live from the scooter"
                        telemetry.lastFrameAt > 0L ->
                            "Offline • last known ${formatLastUpdated(telemetry.lastFrameAt, nowMs)}"
                        else -> "Offline"
                    },
                    color = ReportMuted,
                    fontSize = 11.sp,
                )
            }
            Button(
                onClick = {
                    sheetExisting = null
                    sheetOpen = true
                },
                colors = ButtonDefaults.buttonColors(containerColor = ReportBlue),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Fill-Up", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        LazyColumn(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LiveFuelCard(
                    hasFuel = hasFuel,
                    bars = usableBars,
                    fuelPct = fuelPct,
                    tankLiters = tankLiters,
                    estRange = estRange,
                    projRefill = projRefill,
                    fullTankRange = fullTankRange,
                    effMileage = effMileage,
                    avgMileage = avgMileage,
                    clusterAvg = clusterAvg,
                    validSegmentCount = validSegments.size,
                    exactMileage = exactMileage,
                    live = live,
                )
            }

            item {
                Column(Modifier.fillMaxWidth()) {
                SectionHeader("Mileage & Efficiency")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        Modifier.weight(1f),
                        "Real-world mileage",
                        avgMileage?.let { "${fmt1(it)} km/L" } ?: "—",
                        when {
                            avgMileage != null && exactMileage -> "${validSegments.size} segments • exact"
                            avgMileage != null -> "${validSegments.size} segments • estimated"
                            clusterAvg != null -> "Log 2 full fills for exact km/L"
                            else -> "Need 2+ fill-ups"
                        },
                        ReportGreen,
                    )
                    MetricTile(
                        Modifier.weight(1f),
                        "Cluster economy",
                        clusterAvg?.let { "${it.toInt()} km/L" } ?: "—",
                        "0x19 frame",
                        Color.White,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        Modifier.weight(1f),
                        "Best segment",
                        bestKmL?.let { "${fmt1(it)} km/L" } ?: "—",
                        "Most efficient fill",
                        ReportGreen,
                    )
                    MetricTile(
                        Modifier.weight(1f),
                        "Worst segment",
                        worstKmL?.let { "${fmt1(it)} km/L" } ?: "—",
                        "Lowest fill",
                        ReportOrange,
                    )
                }
                }
            }

            item {
                Column(Modifier.fillMaxWidth()) {
                SectionHeader("Fuel Spend")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        Modifier.weight(1f),
                        "Total spent",
                        if (totalCost > 0f) "₹${totalCost.toInt()}" else "—",
                        "${refills.size} fills logged",
                        Color.White,
                    )
                    MetricTile(
                        Modifier.weight(1f),
                        "Average price",
                        if (avgPrice > 0f) "₹${fmt1(avgPrice)}/L" else "—",
                        "${fmt1(totalLiters)} L total",
                        Color.White,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        Modifier.weight(1f),
                        "Running cost",
                        if (costPerKm > 0f) "₹${fmt2(costPerKm)}/km" else "—",
                        if (trackedKm > 0f) "over ${fmt1(trackedKm)} km" else "Needs 2+ fills",
                        ReportBlue,
                    )
                    MetricTile(
                        Modifier.weight(1f),
                        "Tracked distance",
                        if (trackedKm > 0f) "${fmt1(trackedKm)} km" else "—",
                        "First to last fill",
                        Color.White,
                    )
                }
                }
            }

            if (validSegments.isNotEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth()) {
                    SectionHeader("Efficiency Trend")
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = ReportCard,
                        border = BorderStroke(1.dp, ReportBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "km/L per fill-up (last ${minOf(8, validSegments.size)})",
                                color = ReportMuted,
                                fontSize = 11.sp,
                            )
                            FuelTrendChart(validSegments.takeLast(8))
                            val lastValid = validSegments.last().segmentMileageKmL!!
                            Text(
                                "Latest segment: ${fmt1(lastValid)} km/L" +
                                    (bestKmL?.let { " • Best ${fmt1(it)}" } ?: "") +
                                    (worstKmL?.let { " • Worst ${fmt1(it)}" } ?: ""),
                                color = Color.White,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    }
                }
            }

            item {
                Column(Modifier.fillMaxWidth()) {
                SectionHeader("Ride Performance")
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ReportCard,
                    border = BorderStroke(1.dp, ReportBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        if (perf.rideCount == 0) {
                            Text(
                                "No rides recorded yet. Performance stats appear after your first ride.",
                                color = ReportMuted,
                                fontSize = 12.sp,
                            )
                        } else {
                            KeyValueRow("Rides recorded", "${perf.rideCount}")
                            KeyValueRow("Total distance", "${fmt1(perf.totalDistanceKm)} km")
                            val hours = perf.totalDurationSec / 3600
                            val mins = (perf.totalDurationSec % 3600) / 60
                            KeyValueRow("Time on scooter", "${hours}h ${mins}m")
                            KeyValueRow("Est. fuel used (rides)", "${fmt2(perf.estFuelLiters)} L")
                            KeyValueRow("Est. fuel cost (rides)", "₹${perf.estCostInr.toInt()}")
                            KeyValueRow("Eco score average", "${perf.avgEcoScore} / 100")
                            KeyValueRow("Best eco score", "${perf.bestEcoScore} / 100")
                            KeyValueRow("Top speed", "${perf.topSpeedKmh} km/h")
                            KeyValueRow("Average speed", "${fmt1(perf.avgSpeedKmh)} km/h")
                            KeyValueRow("Harsh brakes", "${perf.totalHarshBrakes}")
                            perf.clusterAvgKmpl?.let { KeyValueRow("Cluster economy (avg)", "$it km/L") }
                        }
                    }
                }
                }
            }

            if (monthly.isNotEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth()) {
                    SectionHeader("Monthly Fuel Summary")
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = ReportCard,
                        border = BorderStroke(1.dp, ReportBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            monthly.take(6).forEach { m ->
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(monthLabel(m.monthKey), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text("₹${m.costInr.toInt()}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    }
                                    Text(
                                        "${m.fills} fills • ${fmt1(m.liters)} L • ${fmt1(m.distanceKm)} km" +
                                            (m.mileageKmL?.let { " • ~${fmt1(it)} km/L" } ?: ""),
                                        color = ReportMuted,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                    }
                }
            }

            item {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(2.dp))
                    SectionHeader("Fill-Up History (${refills.size})")
                }
            }

            if (chronoRefills.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = ReportCard,
                        border = BorderStroke(1.dp, ReportBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "No fill-ups logged yet. Tap Fill-Up above after filling at the pump — logging two or more fills unlocks real-world mileage and range.",
                            color = ReportMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }

            items(chronoRefills.reversed(), key = { it.id }) { r ->
                val seg = segmentById[r.id]
                FillUpRow(
                    refill = r,
                    segment = seg,
                    onEdit = {
                        sheetExisting = r
                        sheetOpen = true
                    },
                    onDelete = { pendingDelete = r },
                )
            }

            item {
                Column(Modifier.fillMaxWidth()) {
                SectionHeader("Mileage Suggestions")
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ReportCard,
                    border = BorderStroke(1.dp, ReportBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        suggestions.forEach { s ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(s.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text(s.detail, color = ReportMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
                }
            }

            item {
                Column(Modifier.fillMaxWidth()) {
                SectionHeader("Fuel Performance Checks")
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ReportCard,
                    border = BorderStroke(1.dp, ReportBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (warnings.isEmpty()) {
                            Text(
                                "All fill-up entries look consistent (odometer increases, litres positive).",
                                color = ReportGreen,
                                fontSize = 12.sp,
                            )
                        } else {
                            warnings.forEach { w ->
                                Text("• $w", color = ReportOrange, fontSize = 12.sp)
                            }
                            Text(
                                "Tap Edit on the affected fill-up to fix it.",
                                color = ReportMuted,
                                fontSize = 11.sp,
                            )
                        }
                        if (telemetry.fuelBars != null && !hasFuel) {
                            Text(
                                "Cluster fuel value ${telemetry.fuelBars} is outside the six-bar gauge, so it is not used for range (raw mapping still provisional).",
                                color = ReportMuted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
                }
            }
        }
    }

    if (sheetOpen) {
        LogFillUpSheet(
            existing = sheetExisting,
            defaultOdoKm = fallbackOdo,
            defaultFuelBars = usableBars,
            onDismiss = { sheetOpen = false },
            onSave = { entity ->
                scope.launch {
                    val prev = sheetExisting
                    if (prev != null) dao.updateRefill(prev, entity) else dao.insertRefill(entity)
                    sheetOpen = false
                }
            },
            onDelete = { r ->
                sheetOpen = false
                pendingDelete = r
            },
        )
    }

    pendingDelete?.let { r ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete fill-up?") },
            text = {
                Text(
                    "Remove the ${fmt2(r.liters)} L fill-up at ${r.odometerKm.toInt()} km? " +
                        "Mileage and segments will be recalculated."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = r
                    pendingDelete = null
                    scope.launch { dao.deleteRefill(target) }
                }) { Text("Delete", color = ReportRed) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title,
        color = ReportMuted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(vertical = 2.dp),
    )
}

@Composable
private fun LiveFuelCard(
    hasFuel: Boolean,
    bars: Int,
    fuelPct: Float,
    tankLiters: Float,
    estRange: Int?,
    projRefill: Int?,
    fullTankRange: Int?,
    effMileage: Float?,
    avgMileage: Float?,
    clusterAvg: Float?,
    validSegmentCount: Int,
    exactMileage: Boolean,
    live: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = ReportCard,
        border = BorderStroke(1.dp, ReportBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.LocalGasStation, contentDescription = null, tint = ReportGreen, modifier = Modifier.size(18.dp))
                    Text("Fuel Status", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
                Surface(shape = RoundedCornerShape(8.dp), color = (if (live) ReportGreen else ReportOrange).copy(alpha = 0.16f)) {
                    Text(
                        if (live) "LIVE" else "LAST KNOWN",
                        color = if (live) ReportGreen else ReportOrange,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("E", color = ReportMuted, fontSize = 11.sp)
                Spacer(Modifier.width(4.dp))
                repeat(Telemetry.FUEL_BAR_MAX) { i ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(18.dp)
                            .background(
                                if (hasFuel && i < bars) ReportGreen else ReportBorder.copy(alpha = 0.55f),
                                RoundedCornerShape(4.dp),
                            )
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text("F", color = ReportMuted, fontSize = 11.sp)
            }
            Text(
                if (hasFuel) "$bars of ${Telemetry.FUEL_BAR_MAX} bars • ${fuelPct.toInt()}% • ${fmt1(tankLiters)} / ${fmt1(AnalyticsCalculator.TANK_LITERS)} L"
                else "No usable fuel reading yet",
                color = Color.White,
                fontSize = 12.sp,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile(
                    Modifier.weight(1f),
                    "Est. range",
                    if (hasFuel && estRange != null) "$estRange km" else "—",
                    when {
                        hasFuel && estRange != null && effMileage != null -> "at ${effMileage.toInt()} km/L"
                        hasFuel -> "needs fill-up mileage"
                        else -> "needs fuel bars"
                    },
                    ReportGreen,
                )
                MetricTile(
                    Modifier.weight(1f),
                    "Until reserve",
                    if (hasFuel && projRefill != null) "$projRefill km" else "—",
                    "0.8 L reserve kept",
                    ReportOrange,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile(
                    Modifier.weight(1f),
                    "Full tank range",
                    if (fullTankRange != null) "$fullTankRange km" else "—",
                    if (effMileage != null) {
                        "${fmt1(AnalyticsCalculator.TANK_LITERS)} L × ${effMileage.toInt()} km/L"
                    } else {
                        "needs fill-up mileage"
                    },
                    Color.White,
                )
                MetricTile(
                    Modifier.weight(1f),
                    "Mileage source",
                    when {
                        avgMileage != null -> "Fill-ups"
                        clusterAvg != null -> "Cluster"
                        else -> "—"
                    },
                    when {
                        avgMileage != null && exactMileage -> "$validSegmentCount segments • exact"
                        avgMileage != null -> "$validSegmentCount segments • est."
                        clusterAvg != null -> "${clusterAvg.toInt()} km/L from cluster"
                        else -> "Log 2 full-tank fills"
                    },
                    Color.White,
                )
            }
        }
    }
}

@Composable
private fun MetricTile(
    modifier: Modifier,
    label: String,
    value: String,
    sub: String,
    valueColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ReportSub,
        modifier = modifier,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, color = ReportMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            Text(value, color = valueColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = ReportMuted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun KeyValueRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = ReportMuted, fontSize = 12.sp)
        Text(value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun monthLabel(key: String): String = runCatching {
    YearMonth.parse(key).format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))
}.getOrDefault(key)

@Composable
private fun FuelTrendChart(segments: List<RefillSegmentResult>) {
    val pts = segments.mapNotNull { it.segmentMileageKmL }
    if (pts.isEmpty()) return
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(84.dp)
            .padding(horizontal = 6.dp, vertical = 8.dp)
    ) {
        val minV = (pts.minOrNull() ?: 30f) - 3f
        val maxV = (pts.maxOrNull() ?: 60f) + 3f
        val span = max(1f, maxV - minV)
        val stepX = if (pts.size > 1) size.width / (pts.size - 1) else size.width
        val coords = pts.mapIndexed { i, v ->
            val x = if (pts.size > 1) i * stepX else size.width / 2f
            val y = size.height - ((v - minV) / span) * size.height
            Offset(x, y)
        }
        val path = Path()
        coords.forEachIndexed { i, p ->
            if (i == 0) {
                path.moveTo(p.x, p.y)
            } else {
                val prev = coords[i - 1]
                val cx = (prev.x + p.x) / 2f
                path.cubicTo(cx, prev.y, cx, p.y, p.x, p.y)
            }
        }
        drawPath(path, color = ReportGreen, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        coords.forEach { p ->
            drawCircle(ReportGreen, radius = 4.dp.toPx(), center = p)
        }
    }
}

@Composable
private fun FillUpRow(
    refill: RefillEntity,
    segment: RefillSegmentResult?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val fmt = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = ReportCard,
        border = BorderStroke(1.dp, ReportBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(fmt.format(Date(refill.timestamp)), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(
                        "${fmt2(refill.liters)} L • ₹${refill.costInr.toInt()}" +
                            (if (refill.pricePerLiter > 0f) " • ₹${fmt1(refill.pricePerLiter)}/L" else "") +
                            " • ${refill.odometerKm.toInt()} km",
                        color = ReportMuted,
                        fontSize = 11.sp,
                    )
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit fill-up", tint = ReportBlue, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete fill-up", tint = ReportRed, modifier = Modifier.size(18.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = (if (refill.isFullTank) ReportGreen else ReportBlue).copy(alpha = 0.16f),
                ) {
                    Text(
                        if (refill.isFullTank) "Full tank" else "Partial +${max(0, refill.postFillBars - refill.preFillBars)} bars",
                        color = if (refill.isFullTank) ReportGreen else ReportBlue,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (refill.isAutoDetected && !refill.isConfirmed) {
                    Surface(shape = RoundedCornerShape(8.dp), color = ReportOrange.copy(alpha = 0.16f)) {
                        Text(
                            "Auto-detected • tap Edit to confirm",
                            color = ReportOrange,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            segment?.let { s ->
                if (s.segmentMileageKmL != null) {
                    Text(
                        "Since previous fill: ${s.distanceKm?.let { "${fmt1(it)} km" } ?: "—"} on ${s.fuelConsumedLiters?.let { "${fmt1(it)} L" } ?: "—"} = ${fmt1(s.segmentMileageKmL)} km/L " +
                            (if (s.isExact) "• exact" else "• estimated"),
                        color = ReportGreen,
                        fontSize = 11.sp,
                    )
                } else if (s.distanceKm != null || s.fuelConsumedLiters != null) {
                    Text(
                        "Since previous fill: ${s.distanceKm?.let { "${fmt1(it)} km" } ?: "—"} — mileage not usable (check readings)",
                        color = ReportOrange,
                        fontSize = 11.sp,
                    )
                }
            }
            if (refill.notes.isNotBlank()) {
                Text(refill.notes, color = ReportMuted, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun BarsStepper(
    label: String,
    value: Int,
    modifier: Modifier = Modifier,
    onChange: (Int) -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Text(label, color = Color.White, fontSize = 11.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onChange((value - 1).coerceIn(0, Telemetry.FUEL_BAR_MAX)) },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(Icons.Filled.Remove, contentDescription = "Decrease $label", tint = Color.White, modifier = Modifier.size(16.dp))
            }
            Text("$value / ${Telemetry.FUEL_BAR_MAX}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            IconButton(
                onClick = { onChange((value + 1).coerceIn(0, Telemetry.FUEL_BAR_MAX)) },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Increase $label", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * Add / confirm / edit a fill-up. Shared by the Analytics card, the history
 * dialog and the fuel report so every path edits the same fields.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogFillUpSheet(
    existing: RefillEntity?,
    defaultOdoKm: Float,
    defaultFuelBars: Int,
    onDismiss: () -> Unit,
    onSave: (RefillEntity) -> Unit,
    onDelete: (RefillEntity) -> Unit = {},
) {
    val ctx = LocalContext.current
    val key = existing?.id
    var timestamp by remember(key) { mutableStateOf(existing?.timestamp ?: System.currentTimeMillis()) }
    var odoText by remember(key) {
        mutableStateOf(
            existing?.odometerKm?.let { trimNum(it) }
                ?: if (defaultOdoKm > 0f) trimNum(defaultOdoKm) else ""
        )
    }
    var litersText by remember(key) {
        mutableStateOf(existing?.liters?.let { fmt2(it) } ?: "")
    }
    var costText by remember(key) {
        mutableStateOf(existing?.costInr?.takeIf { it > 0f }?.let { trimNum(it) } ?: "")
    }
    var fullTank by remember(key) { mutableStateOf(existing?.isFullTank ?: false) }
    var preBars by remember(key) { mutableStateOf((existing?.preFillBars ?: defaultFuelBars).coerceIn(0, Telemetry.FUEL_BAR_MAX)) }
    var postBars by remember(key) { mutableStateOf((existing?.postFillBars ?: defaultFuelBars).coerceIn(0, Telemetry.FUEL_BAR_MAX)) }
    var notes by remember(key) { mutableStateOf(existing?.notes ?: "") }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var askDelete by remember(key) { mutableStateOf(false) }

    val title = when {
        existing == null -> "Log Fill-Up"
        existing.isAutoDetected && !existing.isConfirmed -> "Confirm Auto-Detected Refill"
        else -> "Edit Fill-Up"
    }
    val shownPrice = run {
        val lit = litersText.trim().replace(',', '.').toFloatOrNull()
        val cost = costText.trim().replace(',', '.').toFloatOrNull() ?: 0f
        if (lit != null && lit > 0f) cost / lit else 0f
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = ReportCard) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val c = Calendar.getInstance().apply { timeInMillis = timestamp }
                        DatePickerDialog(
                            ctx,
                            { _, y, m, d ->
                                val nc = Calendar.getInstance().apply {
                                    timeInMillis = timestamp
                                    set(Calendar.YEAR, y)
                                    set(Calendar.MONTH, m)
                                    set(Calendar.DAY_OF_MONTH, d)
                                }
                                timestamp = nc.timeInMillis
                            },
                            c.get(Calendar.YEAR),
                            c.get(Calendar.MONTH),
                            c.get(Calendar.DAY_OF_MONTH),
                        ).show()
                    },
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, ReportBorder),
                ) {
                    Text(
                        SimpleDateFormat("dd MMM yyyy", Locale.US).format(Date(timestamp)),
                        color = Color.White,
                        fontSize = 12.sp,
                    )
                }
                OutlinedButton(
                    onClick = {
                        val c = Calendar.getInstance().apply { timeInMillis = timestamp }
                        TimePickerDialog(
                            ctx,
                            { _, h, min ->
                                val nc = Calendar.getInstance().apply {
                                    timeInMillis = timestamp
                                    set(Calendar.HOUR_OF_DAY, h)
                                    set(Calendar.MINUTE, min)
                                    set(Calendar.SECOND, 0)
                                    set(Calendar.MILLISECOND, 0)
                                }
                                timestamp = nc.timeInMillis
                            },
                            c.get(Calendar.HOUR_OF_DAY),
                            c.get(Calendar.MINUTE),
                            true,
                        ).show()
                    },
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, ReportBorder),
                ) {
                    Text(
                        SimpleDateFormat("HH:mm", Locale.US).format(Date(timestamp)),
                        color = Color.White,
                        fontSize = 12.sp,
                    )
                }
            }

            OutlinedTextField(
                value = odoText,
                onValueChange = { odoText = it },
                label = { Text("Odometer (km)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = litersText,
                    onValueChange = { litersText = it },
                    label = { Text("Litres") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = costText,
                    onValueChange = { costText = it },
                    label = { Text("Cost (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                if (shownPrice > 0f) "Price: ₹${fmt2(shownPrice)} per litre" else "Price per litre appears once litres and cost are filled",
                color = ReportMuted,
                fontSize = 11.sp,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Full Tank", color = Color.White)
                Switch(
                    checked = fullTank,
                    onCheckedChange = { on ->
                        fullTank = on
                        if (on) postBars = Telemetry.FUEL_BAR_MAX
                    },
                )
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BarsStepper("Bars before fill", preBars, Modifier.weight(1f)) { preBars = it }
                BarsStepper("Bars after fill", postBars, Modifier.weight(1f)) { postBars = it }
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            error?.let { msg ->
                Text(msg, color = ReportRed, fontSize = 12.sp)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (existing != null) {
                    OutlinedButton(
                        onClick = { askDelete = true },
                        border = BorderStroke(1.dp, ReportRed),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Delete", color = ReportRed)
                    }
                }
                Button(
                    onClick = {
                        val odo = odoText.trim().replace(',', '.').toFloatOrNull()
                        val lit = litersText.trim().replace(',', '.').toFloatOrNull()
                        val cost = costText.trim().replace(',', '.').toFloatOrNull()
                            ?: if (costText.isBlank()) 0f else null
                        val err = AnalyticsCalculator.validateRefillInput(odo, lit, cost)
                        if (err != null) {
                            error = err
                        } else {
                            error = null
                            val base = existing ?: RefillEntity(
                                timestamp = timestamp,
                                odometerKm = odo!!,
                                liters = lit!!,
                                costInr = cost!!,
                                pricePerLiter = 0f,
                                preFillBars = preBars,
                                postFillBars = postBars,
                                preFillPct = 0f,
                                postFillPct = 0f,
                                isFullTank = fullTank,
                                isAutoDetected = false,
                                isConfirmed = true,
                                notes = notes.trim(),
                            )
                            onSave(
                                base.copy(
                                    timestamp = timestamp,
                                    odometerKm = odo!!,
                                    liters = lit!!,
                                    costInr = cost!!,
                                    pricePerLiter = if (lit > 0f) cost / lit else 0f,
                                    preFillBars = preBars,
                                    postFillBars = postBars,
                                    preFillPct = preBars * 100f / Telemetry.FUEL_BAR_MAX,
                                    postFillPct = postBars * 100f / Telemetry.FUEL_BAR_MAX,
                                    isFullTank = fullTank,
                                    isConfirmed = true,
                                    notes = notes.trim(),
                                )
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ReportBlue),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Save Refill", color = Color.White)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (askDelete) {
        val target = existing
        if (target != null) {
            AlertDialog(
                onDismissRequest = { askDelete = false },
                title = { Text("Delete fill-up?") },
                text = { Text("This removes the fill-up from your history and recalculates mileage.") },
                confirmButton = {
                    TextButton(onClick = {
                        askDelete = false
                        onDelete(target)
                    }) { Text("Delete", color = ReportRed) }
                },
                dismissButton = {
                    TextButton(onClick = { askDelete = false }) { Text("Cancel") }
                },
            )
        }
    }
}
