package dev.tvsopen.analytics

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.tvsopen.session.Session
import dev.tvsopen.session.Telemetry
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val BgOled = Color(0xFF0D0F12)
private val CardBg = Color(0xFF1A1D24)
private val SubTileBg = Color(0xFF222630)
private val CardBorder = Color(0xFF2A2F3A)
private val PrimaryBlue = Color(0xFF0A66FF)
private val EcoGreen = Color(0xFF22C55E)
private val PowerOrange = Color(0xFFF59E0B)
private val TextMuted = Color(0xFF9CA3AF)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AnalyticsDatabase.get(ctx) }
    val dao = remember { db.dao() }

    val telemetry by Session.telemetry.collectAsState()
    val isConnected = telemetry.odometerKm != null || telemetry.fuelBars != null

    val refills by dao.observeAllRefills().collectAsState(initial = emptyList())
    val unconfirmed by dao.observeUnconfirmedRefills().collectAsState(initial = emptyList())
    val todayEpoch = remember { LocalDate.now().toEpochDay() }
    val weekStartEpoch = remember { todayEpoch - 6L }
    val monthStartMs = remember {
        LocalDate.now().withDayOfMonth(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    val weekRides by dao.observeRidesSince(weekStartEpoch).collectAsState(initial = emptyList())
    val allRides by dao.observeAllRides().collectAsState(initial = emptyList())
    val avgDaily30d by dao.observeAvgDailyKm30d(todayEpoch - 30L).collectAsState(initial = 20f)

    val cloudState by CloudSyncManager.stateFlow.collectAsState()
    var syncStatus by remember(cloudState.status) { mutableStateOf(if (cloudState.isSignedIn) cloudState.status else AnalyticsBackupManager.getSyncStatus(ctx)) }
    var showLogSheet by remember { mutableStateOf(false) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var showTipsDialog by remember { mutableStateOf(false) }
    var showTelematicsDialog by remember { mutableStateOf(false) }
    var confirmTarget by remember { mutableStateOf<RefillEntity?>(null) }
    var selectedRideId by remember { mutableStateOf<Long?>(null) }
    if (selectedRideId != null) {
        RideDetailScreen(rideId = selectedRideId!!) { selectedRideId = null }
        return
    }

    val csvExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            runCatching {
                val csv = buildMonthlyDailyCsv(allRides)
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
                android.widget.Toast.makeText(ctx, "Saved Monthly & Daily CSV", android.widget.Toast.LENGTH_SHORT).show()
            }.onFailure {
                android.widget.Toast.makeText(ctx, "CSV export failed", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            if (AnalyticsBackupManager.exportToUri(ctx, uri, dao)) syncStatus = "Cloud Synced"
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            if (AnalyticsBackupManager.importFromUri(ctx, uri, dao) > 0) syncStatus = "Cloud Synced"
        }
    }

    val chronoRefills = remember(refills) { refills.sortedBy { it.timestamp } }
    val segments = remember(chronoRefills) { AnalyticsCalculator.computeSegments(chronoRefills) }
    val avgMileage = remember(segments) { AnalyticsCalculator.weightedAvgMileage(segments) }
    val effMileage = avgMileage ?: 45.0f
    val fuelBars = telemetry.fuelBars ?: 0
    val fuelPct = (fuelBars.coerceIn(0, Telemetry.FUEL_BAR_MAX) / Telemetry.FUEL_BAR_MAX.toFloat()) * 100f
    val tankLiters = AnalyticsCalculator.currentTankLiters(fuelPct)
    val estRange = AnalyticsCalculator.estRangeKm(fuelPct, effMileage).toInt()
    val projRefill = AnalyticsCalculator.projectedRefillKm(fuelPct, effMileage).toInt()
    val odoKm = telemetry.odometerKm?.toFloat()
        ?: dev.tvsopen.prefs.RidePrefs.load(ctx).lastOdometerKm.takeIf { it > 0f }
        ?: allRides.firstOrNull()?.endOdometerKm
        ?: chronoRefills.lastOrNull()?.odometerKm
        ?: 0f
    val todayKm = weekRides.filter { it.dateEpochDay == todayEpoch }.sumOf { it.distanceKm.toDouble() }.toFloat()

    val monthRefills = refills.filter { it.timestamp >= monthStartMs }
    val monthCost = monthRefills.sumOf { it.costInr.toDouble() }.toFloat()
    val monthKm = max(1f, allRides.filter { it.startTimeMs >= monthStartMs }.sumOf { it.distanceKm.toDouble() }.toFloat())
    val costPerKm = monthCost / monthKm

    val latestRide = allRides.firstOrNull()
    val ecoScore = latestRide?.ecoScore
    val topSpeed = telemetry.topSpeedKmh ?: latestRide?.topSpeedKmh
    val avgSpeed = latestRide?.avgSpeedKmh ?: 0f
    val ecoZone = latestRide?.ecoPct ?: 0f
    val cruiseZone = latestRide?.cruisePct ?: 0f
    val powerZone = latestRide?.powerPct ?: 0f
    val idlePct = latestRide?.let {
        if (it.durationSec > 0) (it.idleSec * 100f / it.durationSec) else 0f
    }
    val harshBrakes = latestRide?.harshBrakeCount
    val smoothAccel = latestRide?.smoothAccelPct

    val servicePred = remember(odoKm, avgDaily30d) { AnalyticsCalculator.predictService(odoKm, avgDaily30d) }
    val weeklyKm = weekRides.sumOf { it.distanceKm.toDouble() }.toFloat()
    val weeklySec = weekRides.sumOf { it.durationSec }
    val co2Saved = AnalyticsCalculator.co2SavedKg(weeklyKm, effMileage)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgOled)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header + BLE & Cloud Sync Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Analytics", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (isConnected) EcoGreen else PowerOrange))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (isConnected) "Jupiter 125 • Connected" else "Jupiter 125 • Offline",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = PrimaryBlue.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, PrimaryBlue.copy(alpha = 0.35f)),
                modifier = Modifier.clickable { showHistoryDialog = true },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Filled.CloudDone, null, tint = PrimaryBlue, modifier = Modifier.size(14.dp))
                    Text(syncStatus, color = PrimaryBlue, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }

        // Hero 3-Stat Glance Strip
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CardBg,
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("MILEAGE", color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        avgMileage?.let { "${String.format(Locale.US, "%.1f", it)}" } ?: "—",
                        color = if (avgMileage != null) EcoGreen else Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(if (avgMileage != null) "km/L" else "${refills.size} refills", color = TextMuted, fontSize = 11.sp)
                }
                Box(Modifier.width(1.dp).height(42.dp).background(CardBorder))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("EST. RANGE", color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (fuelBars > 0) "$estRange" else "—",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(if (fuelBars > 0) "km • ${fuelPct.toInt()}%" else "Offline", color = TextMuted, fontSize = 11.sp)
                }
                Box(Modifier.width(1.dp).height(42.dp).background(CardBorder))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("ODOMETER", color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (odoKm > 0f) "${odoKm.toInt()}" else "—",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text("km total", color = TextMuted, fontSize = 11.sp)
                }
            }
        }

        // All-Time Collective Dashboard (totals, weekday heatmap, records)
        AllTimeDashboardCard(allRides)

        // Auto-Refill Confirmation Banner
        if (unconfirmed.isNotEmpty()) {
            val u = unconfirmed.first()
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PowerOrange.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, PowerOrange),
                modifier = Modifier.fillMaxWidth().clickable { confirmTarget = u; showLogSheet = true },
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Filled.LocalGasStation, null, tint = PowerOrange, modifier = Modifier.size(18.dp))
                    Text(
                        "Confirm Auto-Refill (+${u.postFillBars - u.preFillBars} bars @ ${u.odometerKm.toInt()} km)",
                        color = PowerOrange,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Filled.ChevronRight, null, tint = PowerOrange, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Fuel & Tank Card (clean, uncluttered)
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CardBg,
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.LocalGasStation, null, tint = EcoGreen, modifier = Modifier.size(18.dp))
                        Column {
                            Text("Fuel & Tank", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text("${refills.size} logged fill-ups", color = TextMuted, fontSize = 11.sp)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconButton(onClick = { showHistoryDialog = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Filled.History, contentDescription = "History & Backup", tint = TextMuted, modifier = Modifier.size(19.dp))
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = PrimaryBlue,
                            modifier = Modifier.clickable { confirmTarget = null; showLogSheet = true },
                        ) {
                            Text(
                                "+ Log Fill-Up",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }

                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            if (fuelBars > 0) "Tank: ${String.format(Locale.US, "%.1f", tankLiters)} / 5.0 L" else "Tank: — / 5.0 L",
                            color = Color.White,
                            fontSize = 12.sp,
                        )
                        Text(if (fuelBars > 0) "${fuelPct.toInt()}%" else "—", color = EcoGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(SubTileBg)) {
                        if (fuelBars > 0) {
                            Box(
                                Modifier.fillMaxWidth((fuelPct / 100f).coerceIn(0.02f, 1f)).fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Brush.horizontalGradient(listOf(PrimaryBlue, EcoGreen)))
                            )
                        }
                    }
                }

                if (segments.any { it.segmentMileageKmL != null }) {
                    FuelSplineChart(segments.takeLast(6))
                }

                val lastR = refills.firstOrNull()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "Last: " + (lastR?.let { "${String.format(Locale.US, "%.1f", it.liters)}L • ₹${it.costInr.toInt()}" } ?: "—"),
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                    Text(
                        "Month: " + if (monthCost > 0f) "₹${monthCost.toInt()} (₹${String.format(Locale.US, "%.1f", costPerKm)}/km)" else "—",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                    Text(
                        if (fuelBars > 0) "Refill ~${projRefill}km" else "Refill —",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        // Recent Rides & Weekly Trend (front & center)
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CardBg,
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Recent Rides", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        val h = weeklySec / 3600
                        val m = (weeklySec % 3600) / 60
                        Text(
                            if (allRides.isNotEmpty()) {
                                "Today ${String.format(Locale.US, "%.1f", todayKm)} km • Week ${weeklyKm.toInt()} km (${h}h ${m}m) • ${String.format(Locale.US, "%.1f", co2Saved)} kg CO₂"
                            } else {
                                "Today ${String.format(Locale.US, "%.1f", todayKm)} km • Auto-saves on key-off"
                            },
                            color = TextMuted,
                            fontSize = 11.sp,
                        )
                    }
                    WeeklyBarChart(weekRides, todayEpoch)
                }
            }
        }

        allRides.take(10).forEach { ride ->
            val wps by dao.observeWaypointsForRide(ride.id).collectAsState(initial = emptyList())
            val rideFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.US) }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier.fillMaxWidth().clickable { selectedRideId = ride.id },
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MiniRouteThumbnail(wps)
                    Column(Modifier.weight(1f)) {
                        Text(rideFmt.format(Date(ride.startTimeMs)), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${ride.durationSec / 60} min • ${ride.topSpeedKmh} / ${String.format(Locale.US, "%.1f", ride.avgSpeedKmh)} km/h", color = TextMuted, fontSize = 11.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Surface(shape = RoundedCornerShape(8.dp), color = EcoGreen.copy(alpha = 0.16f)) {
                            Text("${ride.ecoScore} Eco", color = EcoGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("${String.format(Locale.US, "%.1f", ride.distanceKm)} km • ₹${ride.estimatedCostInr.toInt()}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Riding Style & Eco Card (sleek, no 6-box grid)
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CardBg,
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Riding Style", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (ecoScore != null) "Eco Score $ecoScore / 100" else "Eco Score —",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            when {
                                ecoScore == null -> "Ride once to unlock style profile"
                                ecoScore >= 85 -> "Excellent Riding Profile"
                                ecoScore >= 70 -> "Balanced Commuter"
                                else -> "Spirited / Power Heavy"
                            },
                            color = TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                    EcoArc(ecoScore ?: 0)
                }

                Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
                    Box(Modifier.weight(max(1f, ecoZone)).fillMaxHeight().background(EcoGreen))
                    Box(Modifier.weight(max(1f, cruiseZone)).fillMaxHeight().background(PrimaryBlue))
                    Box(Modifier.weight(max(1f, powerZone)).fillMaxHeight().background(PowerOrange))
                }

                Text(
                    if (latestRide != null) {
                        "Top ${topSpeed ?: 0} km/h • Avg ${String.format(Locale.US, "%.1f", avgSpeed)} km/h • Idle ${String.format(Locale.US, "%.0f", idlePct ?: 0f)}% • Harsh ${harshBrakes ?: 0} • Smooth ${(smoothAccel ?: 0f).toInt()}%"
                    } else {
                        "Eco / Cruise / Power zones & braking stats appear after your first ride"
                    },
                    color = TextMuted,
                    fontSize = 11.sp,
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Driving Tips",
                        color = PrimaryBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { showTipsDialog = true }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Telematics Log",
                        color = PrimaryBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { showTelematicsDialog = true }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        // Vehicle Health & Next Service (compact 1-row footer)
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CardBg,
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Next Service", color = TextMuted, fontSize = 11.sp)
                    Text(
                        if (odoKm > 0f) "In ${servicePred.remainingKm} km (~${servicePred.estimatedDays}d)" else "Waiting for odometer",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    Text(if (odoKm > 0f) servicePred.tierLabel else "Connect scooter", color = if (odoKm > 0f) EcoGreen else TextMuted, fontSize = 11.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SubMetricTile(Modifier.width(64.dp), "Batt", telemetry.batteryVoltage?.let { "${String.format(Locale.US, "%.1f", it / 10f)}V" } ?: "—")
                    SubMetricTile(Modifier.width(60.dp), "RPM", telemetry.engineRpm?.let { "$it" } ?: "—")
                    SubMetricTile(Modifier.width(64.dp), "Fuel", telemetry.fuelBars?.let { "$it/${Telemetry.FUEL_BAR_MAX}" } ?: "—")
                }
            }
        }
    }
    if (showLogSheet) {
        LogFillUpSheet(
            initialOdo = confirmTarget?.odometerKm ?: odoKm,
            initialPreBars = confirmTarget?.preFillBars ?: fuelBars,
            initialPostBars = confirmTarget?.postFillBars ?: fuelBars,
            existing = confirmTarget,
            onDismiss = { showLogSheet = false },
            onSave = { entity ->
                scope.launch {
                    if (confirmTarget != null) dao.updateRefill(entity) else dao.insertRefill(entity)
                    showLogSheet = false
                }
            }
        )
    }

    if (showHistoryDialog) {
        HistoryAndBackupDialog(
            refills = refills,
            onExport = { exportLauncher.launch("jupiter_analytics_backup.json") },
            onExportCsv = { csvExportLauncher.launch("TVS_Ride_Summary.csv") },
            onImport = { importLauncher.launch(arrayOf("application/json")) },
            onDismiss = { showHistoryDialog = false }
        )
    }

    if (showTipsDialog) {
        AlertDialog(
            onDismissRequest = { showTipsDialog = false },
            title = { Text("Driving Style Tips") },
            text = { Text("Keep speed between 35–50 km/h for peak Eco efficiency, enable IntelliGO (ISG) at signals, and avoid >2.8 m/s² hard braking.") },
            confirmButton = { TextButton(onClick = { showTipsDialog = false }) { Text("OK") } }
        )
    }

    if (showTelematicsDialog) {
        AlertDialog(
            onDismissRequest = { showTelematicsDialog = false },
            title = { Text("Telematics Log") },
            text = { Text("Recorded ${allRides.size} ride sessions. Latest Eco Score: $ecoScore/100, Harsh Brakes: $harshBrakes.") },
            confirmButton = { TextButton(onClick = { showTelematicsDialog = false }) { Text("OK") } }
        )
    }
}

@Composable
private fun KpiTile(modifier: Modifier, label: String, value: String, sub: String?, subColor: Color) {
    Surface(shape = RoundedCornerShape(12.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(label, color = TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(value, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) {
                Text(sub, color = subColor, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SubMetricTile(modifier: Modifier, label: String, value: String) {
    Surface(shape = RoundedCornerShape(10.dp), color = SubTileBg, modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(label, color = TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(value, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EcoArc(score: Int) {
    Canvas(Modifier.size(56.dp)) {
        drawArc(color = SubTileBg, startAngle = 135f, sweepAngle = 270f, useCenter = false, style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round))
        drawArc(color = EcoGreen, startAngle = 135f, sweepAngle = (score.coerceIn(0, 100) / 100f) * 270f, useCenter = false, style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun FuelSplineChart(segments: List<RefillSegmentResult>) {
    val pts = segments.mapNotNull { it.segmentMileageKmL }
    if (pts.isEmpty()) {
        Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
            Text("Log 2+ refills to plot efficiency trend", color = TextMuted, fontSize = 12.sp)
        }
        return
    }
    Canvas(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 8.dp, vertical = 6.dp)) {
        val minV = (pts.minOrNull() ?: 30f) - 2f
        val maxV = (pts.maxOrNull() ?: 60f) + 2f
        val span = max(1f, maxV - minV)
        val stepX = if (pts.size > 1) size.width / (pts.size - 1) else size.width
        val path = Path()
        val coords = pts.mapIndexed { i, v ->
            val x = if (pts.size > 1) i * stepX else size.width / 2f
            val y = size.height - ((v - minV) / span) * size.height
            Offset(x, y)
        }
        coords.forEachIndexed { i, p ->
            if (i == 0) path.moveTo(p.x, p.y) else {
                val prev = coords[i - 1]
                val cx = (prev.x + p.x) / 2f
                path.cubicTo(cx, prev.y, cx, p.y, p.x, p.y)
            }
        }
        drawPath(path, color = EcoGreen, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        coords.forEachIndexed { i, p ->
            val confirmed = segments.filter { it.segmentMileageKmL != null }.getOrNull(i)?.refill?.isConfirmed ?: true
            if (confirmed) {
                drawCircle(EcoGreen, radius = 4.5.dp.toPx(), center = p)
            } else {
                drawCircle(CardBg, radius = 4.5.dp.toPx(), center = p)
                drawCircle(EcoGreen, radius = 4.5.dp.toPx(), center = p, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

@Composable
private fun WeeklyBarChart(rides: List<RideSessionEntity>, todayEpoch: Long) {
    val days = (0..6).map { todayEpoch - (6 - it) }
    val totals = days.map { d -> rides.filter { it.dateEpochDay == d }.sumOf { it.distanceKm.toDouble() }.toFloat() }
    val maxKm = max(10f, totals.maxOrNull() ?: 10f)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        totals.forEachIndexed { idx, km ->
            val frac = (km / maxKm).coerceIn(0.12f, 1f)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.width(12.dp).height((36 * frac).dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (km > 20f) EcoGreen else PrimaryBlue)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LogFillUpSheet(
    initialOdo: Float,
    initialPreBars: Int,
    initialPostBars: Int,
    existing: RefillEntity?,
    onDismiss: () -> Unit,
    onSave: (RefillEntity) -> Unit
) {
    var odoText by remember { mutableStateOf(if (initialOdo > 0f) initialOdo.toString() else "") }
    var litersText by remember { mutableStateOf(existing?.liters?.toString() ?: String.format(Locale.US, "%.2f", max(0, initialPostBars - initialPreBars) * 0.625f)) }
    var costText by remember { mutableStateOf(if ((existing?.costInr ?: 0f) > 0f) existing!!.costInr.toString() else "") }
    var isFullTank by remember { mutableStateOf(existing?.isFullTank ?: false) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = CardBg) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (existing != null) "Confirm Auto-Detected Refill" else "Log Fill-Up", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(value = odoText, onValueChange = { odoText = it }, label = { Text("Odometer (km)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = litersText, onValueChange = { litersText = it }, label = { Text("Liters") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = costText, onValueChange = { costText = it }, label = { Text("Cost (₹)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Full Tank", color = Color.White)
                Switch(checked = isFullTank, onCheckedChange = { isFullTank = it })
            }
            Button(
                onClick = {
                    val odo = odoText.toFloatOrNull() ?: initialOdo
                    val lit = litersText.toFloatOrNull() ?: 1.0f
                    val cost = costText.toFloatOrNull() ?: 0f
                    onSave(
                        (existing ?: RefillEntity(
                            timestamp = System.currentTimeMillis(),
                            odometerKm = odo,
                            liters = lit,
                            costInr = cost,
                            pricePerLiter = if (lit > 0f) cost / lit else 0f,
                            preFillBars = initialPreBars,
                            postFillBars = initialPostBars,
                            preFillPct = initialPreBars * 12.5f,
                            postFillPct = initialPostBars * 12.5f,
                            isFullTank = isFullTank,
                            isAutoDetected = false,
                            isConfirmed = true
                        )).copy(
                            odometerKm = odo,
                            liters = lit,
                            costInr = cost,
                            pricePerLiter = if (lit > 0f) cost / lit else 0f,
                            isFullTank = isFullTank,
                            isConfirmed = true
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save Refill", color = Color.White) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun HistoryAndBackupDialog(
    refills: List<RefillEntity>,
    onExport: () -> Unit,
    onExportCsv: () -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.US) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(12.dp), shape = RoundedCornerShape(20.dp), color = CardBg) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Full Analytics History", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onExport, colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue), modifier = Modifier.weight(1f)) {
                        Text("Export JSON", color = Color.White)
                    }
                    OutlinedButton(onClick = onImport, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.weight(1f)) {
                        Text("Import JSON", color = Color.White)
                    }
                }
                Button(
                    onClick = onExportCsv,
                    colors = ButtonDefaults.buttonColors(containerColor = EcoGreen),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Export Monthly & Daily CSV (Excel)", color = Color.Black, fontWeight = FontWeight.SemiBold)
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(refills) { r ->
                        Surface(shape = RoundedCornerShape(12.dp), color = SubTileBg, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text("${fmt.format(Date(r.timestamp))} • ${if (r.isFullTank) "Full Tank" else "Partial (+${r.postFillBars - r.preFillBars} bars)"}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("${String.format(Locale.US, "%.2f", r.liters)} L • ₹${r.costInr.toInt()} @ ${r.odometerKm.toInt()} km", color = TextMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun buildMonthlyDailyCsv(rides: List<RideSessionEntity>): String {
    val sb = StringBuilder()
    val monthFmt = java.text.SimpleDateFormat("yyyy-MM", Locale.US)
    val dayFmt = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)

    sb.appendLine("MONTHLY SUMMARY")
    sb.appendLine("Month,Rides,Total Distance (km),Moving (min),Idle (min),Avg Speed (km/h),Top Speed (km/h),Est Fuel (L),Est Cost (INR),Avg Eco Score,ISG Saved (s),Harsh Brakes")
    val byMonth = rides.groupBy { monthFmt.format(java.util.Date(it.startTimeMs)) }.toSortedMap(reverseOrder())
    for ((month, list) in byMonth) {
        val dist = list.sumOf { it.distanceKm.toDouble() }
        val moving = list.sumOf { it.movingSec } / 60
        val idle = list.sumOf { it.idleSec } / 60
        val avgSpd = list.map { it.avgSpeedKmh.toDouble() }.average()
        val topSpd = list.maxOf { it.topSpeedKmh }
        val fuel = list.sumOf { it.estimatedFuelLiters.toDouble() }
        val cost = list.sumOf { it.estimatedCostInr.toDouble() }
        val eco = list.map { it.ecoScore.toDouble() }.average()
        val isg = list.sumOf { it.isgActiveSec }
        val harsh = list.sumOf { it.harshBrakeCount }
        sb.appendLine("$month,${list.size},${String.format(Locale.US, "%.2f", dist)},$moving,$idle,${String.format(Locale.US, "%.1f", avgSpd)},$topSpd,${String.format(Locale.US, "%.2f", fuel)},${String.format(Locale.US, "%.0f", cost)},${String.format(Locale.US, "%.0f", eco)},$isg,$harsh")
    }

    sb.appendLine()
    sb.appendLine("DAILY BREAKDOWN")
    sb.appendLine("Date,Month,Rides,Distance (km),Moving (min),Idle (min),Avg Speed (km/h),Top Speed (km/h),Est Fuel (L),Est Cost (INR),Avg Eco Score,Start Odo (km),End Odo (km),ISG Saved (s),Harsh Brakes")
    val byDay = rides.groupBy { dayFmt.format(java.util.Date(it.startTimeMs)) }.toSortedMap(reverseOrder())
    for ((day, list) in byDay) {
        val month = day.substring(0, 7)
        val dist = list.sumOf { it.distanceKm.toDouble() }
        val moving = list.sumOf { it.movingSec } / 60
        val idle = list.sumOf { it.idleSec } / 60
        val avgSpd = list.map { it.avgSpeedKmh.toDouble() }.average()
        val topSpd = list.maxOf { it.topSpeedKmh }
        val fuel = list.sumOf { it.estimatedFuelLiters.toDouble() }
        val cost = list.sumOf { it.estimatedCostInr.toDouble() }
        val eco = list.map { it.ecoScore.toDouble() }.average()
        val startOdo = list.minOf { it.startOdometerKm }
        val endOdo = list.maxOf { it.endOdometerKm }
        val isg = list.sumOf { it.isgActiveSec }
        val harsh = list.sumOf { it.harshBrakeCount }
        sb.appendLine("$day,$month,${list.size},${String.format(Locale.US, "%.2f", dist)},$moving,$idle,${String.format(Locale.US, "%.1f", avgSpd)},$topSpd,${String.format(Locale.US, "%.2f", fuel)},${String.format(Locale.US, "%.0f", cost)},${String.format(Locale.US, "%.0f", eco)},${startOdo.toInt()},${endOdo.toInt()},$isg,$harsh")
    }
    return sb.toString()
}
