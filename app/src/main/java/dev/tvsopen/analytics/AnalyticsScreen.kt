package dev.tvsopen.analytics

import android.app.DatePickerDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tvsopen.session.Session
import dev.tvsopen.session.Telemetry
import dev.tvsopen.session.formatLastUpdated
import dev.tvsopen.transport.ConnectionState
import dev.tvsopen.prefs.ReminderStore
import dev.tvsopen.ui.rememberNowTick
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

private enum class AnalyticsTab(val label: String) {
    MILEAGE("Mileage"),
    FUEL("Fuel"),
    RIDES("Rides & Tips"),
}

/**
 * Analytics hub. A glance strip (mileage / range / odometer) stays visible
 * above three tabs so each screen answers one question:
 *
 *  - Mileage: how many km/L the scooter returns, and how exact that number is.
 *  - Fuel: tank level, range and recent fill-ups; tap through to the full
 *    Fuel & Performance report for editing fill-ups.
 *  - Rides & Tips: ride history, riding style, data-based mileage suggestions
 *    and the next service.
 */
@Composable
fun AnalyticsScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AnalyticsDatabase.get(ctx) }
    val dao = remember { db.dao() }

    val telemetry by Session.telemetry.collectAsState()
    val connection by Session.connection.collectAsState()
    val isConnected = connection.state == ConnectionState.CONNECTED
    val nowMs = rememberNowTick()
    val live = isConnected && telemetry.isFresh(nowMs)
    val lastKnownAt = telemetry.lastFrameAt

    val refills by dao.observeAllRefills().collectAsState(initial = emptyList())
    val unconfirmed by dao.observeUnconfirmedRefills().collectAsState(initial = emptyList())
    // Recompute day/week/month windows when the clock crosses a minute so
    // "Today", "This week" and "Month" stay right if the screen stays open.
    val minuteBucket = nowMs / 60_000L
    val todayEpoch = remember(minuteBucket) { LocalDate.now().toEpochDay() }
    val weekStartEpoch = remember(todayEpoch) { todayEpoch - 6L }
    val monthStartMs = remember(minuteBucket) {
        LocalDate.now().withDayOfMonth(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    val weekRides by dao.observeRidesSince(weekStartEpoch).collectAsState(initial = emptyList())
    val allRides by dao.observeAllRides().collectAsState(initial = emptyList())
    val avgDaily30dFlow = remember(todayEpoch) { dao.observeAvgDailyKm30d(todayEpoch - 30L) }
    val avgDaily30d by avgDaily30dFlow.collectAsState(initial = null as Float?)

    val cloudState by CloudSyncManager.stateFlow.collectAsState()
    var syncNote by remember { mutableStateOf<String?>(null) }
    val syncText = syncNote ?: if (cloudState.isSignedIn) cloudState.status else AnalyticsBackupManager.getSyncStatus(ctx)

    var tab by remember { mutableStateOf(AnalyticsTab.MILEAGE) }
    var showLogSheet by remember { mutableStateOf(false) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var showFuelReport by remember { mutableStateOf(false) }
    var showTipsDialog by remember { mutableStateOf(false) }
    var showTelematicsDialog by remember { mutableStateOf(false) }
    var confirmTarget by remember { mutableStateOf<RefillEntity?>(null) }
    var selectedRideId by remember { mutableStateOf<Long?>(null) }
    if (showFuelReport) {
        FuelReportScreen(onBack = { showFuelReport = false })
        return
    }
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
            if (AnalyticsBackupManager.exportToUri(ctx, uri, dao)) syncNote = "Cloud Synced"
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            if (AnalyticsBackupManager.importFromUri(ctx, uri, dao) > 0) syncNote = "Cloud Synced"
        }
    }

    val chronoRefills = remember(refills) { refills.sortedBy { it.timestamp } }
    val segments = remember(chronoRefills) { AnalyticsCalculator.computeSegments(chronoRefills) }
    val avgMileage = remember(segments) { AnalyticsCalculator.weightedAvgMileage(segments) }
    val exactMileage = remember(segments) { AnalyticsCalculator.hasExactMileage(segments) }
    val clusterMileage = telemetry.avgEconomyKmpl?.toFloat()
    // Fill-up mileage is the real measure; the cluster's 0x19 economy is the
    // fallback while there are not yet two fills to compare. With neither,
    // there is no mileage yet and range is shown as "—", never a made-up
    // default km/L.
    val displayMileage = avgMileage ?: clusterMileage
    val mileageSource = when {
        avgMileage != null && exactMileage -> "km/L • fills, exact"
        avgMileage != null -> "km/L • fills, est."
        clusterMileage != null -> "km/L • cluster"
        refills.size == 1 -> "1 fill-up"
        else -> "${refills.size} fill-ups"
    }
    val fuelBarsRaw = telemetry.fuelBars
    val hasFuel = fuelBarsRaw?.let { it in 0..Telemetry.FUEL_BAR_MAX } == true
    val fuelBars = if (hasFuel) fuelBarsRaw!! else 0
    val fuelPct = (fuelBars / Telemetry.FUEL_BAR_MAX.toFloat()) * 100f
    val tankLiters = AnalyticsCalculator.currentTankLiters(fuelPct)
    val estRange = displayMileage?.let { AnalyticsCalculator.estRangeKm(fuelPct, it).toInt() }
    val projRefill = displayMileage?.let { AnalyticsCalculator.projectedRefillKm(fuelPct, it).toInt() }
    val rememberedOdo = remember(allRides, refills, telemetry.odometerKm) {
        dev.tvsopen.prefs.RidePrefs.load(ctx).lastOdometerKm
    }
    val odoKm = telemetry.odometerKm?.toFloat()
        ?: rememberedOdo.takeIf { it > 0f }
        ?: allRides.firstOrNull()?.endOdometerKm
        ?: chronoRefills.lastOrNull()?.odometerKm
        ?: 0f
    val todayKm = weekRides.filter { it.dateEpochDay == todayEpoch }.sumOf { it.distanceKm.toDouble() }.toFloat()

    val monthRefills = refills.filter { it.timestamp >= monthStartMs }
    val monthCost = monthRefills.sumOf { it.costInr.toDouble() }.toFloat()
    val monthKm = allRides.filter { it.startTimeMs >= monthStartMs }.sumOf { it.distanceKm.toDouble() }.toFloat()
    val costPerKm: Float? = if (monthKm > 0f && monthCost > 0f) monthCost / monthKm else null

    val latestRide = allRides.firstOrNull()
    val ecoScore = latestRide?.ecoScore
    val topSpeed = telemetry.topSpeedKmh ?: latestRide?.topSpeedKmh
    val avgSpeed = latestRide?.avgSpeedKmh ?: 0f
    val ecoZone = latestRide?.ecoPct ?: 0f
    val cruiseZone = latestRide?.cruisePct ?: 0f
    val powerZone = latestRide?.powerPct ?: 0f
    val idlePct = latestRide?.let {
        if (it.durationSec > 0) (it.idleSec * 100f / it.durationSec) else 0f
    } ?: 0f
    val harshBrakes = latestRide?.harshBrakeCount
    val smoothAccel = latestRide?.smoothAccelPct

    val servicePred = remember(odoKm, avgDaily30d) { AnalyticsCalculator.predictService(odoKm, avgDaily30d) }
    var documents by remember(todayEpoch) {
        mutableStateOf(ReminderStore.documents(ctx, todayEpoch))
    }
    val openDocPicker: (String) -> Unit = { key ->
        val current = ReminderStore.expiryEpochDay(ctx, key).takeIf { it > 0L }
            ?.let { LocalDate.ofEpochDay(it) } ?: LocalDate.now()
        val dlg = DatePickerDialog(
            ctx,
            { _, y, m, d ->
                ReminderStore.setExpiryEpochDay(ctx, key, LocalDate.of(y, m + 1, d).toEpochDay())
                documents = ReminderStore.documents(ctx, todayEpoch)
                ReminderNotifier.checkAndNotify(ctx, odoKm, avgDaily30d, todayEpoch)
            },
            current.year,
            current.monthValue - 1,
            current.dayOfMonth,
        )
        dlg.setButton(DatePickerDialog.BUTTON_NEUTRAL, "Clear") { _, _ ->
            ReminderStore.clearExpiry(ctx, key)
            documents = ReminderStore.documents(ctx, todayEpoch)
        }
        dlg.show()
    }
    LaunchedEffect(odoKm, todayEpoch) {
        ReminderNotifier.checkAndNotify(ctx, odoKm, avgDaily30d, todayEpoch)
    }
    val weeklyKm = weekRides.sumOf { it.distanceKm.toDouble() }.toFloat()
    val weeklySec = weekRides.sumOf { it.durationSec }
    val co2Saved = displayMileage?.let { AnalyticsCalculator.co2SavedKg(weeklyKm, it) } ?: 0f
    val tips = remember(segments, allRides, telemetry.avgEconomyKmpl) {
        AnalyticsCalculator.mileageSuggestions(segments, allRides, telemetry.avgEconomyKmpl)
    }
    val scroll = remember(tab) { ScrollState(0) }
    val routeThumbnail: @Composable (Long) -> Unit = { rideId ->
        val wps by dao.observeWaypointsForRide(rideId).collectAsState(initial = emptyList())
        MiniRouteThumbnail(wps)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AnBg)
            .padding(horizontal = 16.dp)
            .padding(top = 14.dp)
    ) {
        // Title + primary action
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Analytics", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = AnBlue,
                modifier = Modifier.clickable {
                    confirmTarget = null
                    showLogSheet = true
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Add, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Text("Fill-Up", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(4.dp))

        // Connection status + cloud sync pill (taps into history & backup)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (live) AnGreen else AnOrange))
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        live -> "Jupiter 125 • Connected"
                        lastKnownAt > 0L -> "Jupiter 125 • Offline • last known ${formatLastUpdated(lastKnownAt, nowMs)}"
                        else -> "Jupiter 125 • Offline"
                    },
                    color = AnMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = AnBlue.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, AnBlue.copy(alpha = 0.35f)),
                modifier = Modifier.clickable { showHistoryDialog = true },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Filled.CloudDone, null, tint = AnBlue, modifier = Modifier.size(14.dp))
                    Text(
                        syncText,
                        color = AnBlue,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(88.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        GlanceStrip(
            displayMileage = displayMileage,
            mileageSource = mileageSource,
            hasFuel = hasFuel,
            estRange = estRange,
            fuelPct = fuelPct,
            live = live,
            lastKnownAt = lastKnownAt,
            odoKm = odoKm,
        )
        Spacer(Modifier.height(12.dp))

        AnalyticsTabBar(selected = tab, onSelect = { tab = it })
        Spacer(Modifier.height(10.dp))

        if (unconfirmed.isNotEmpty()) {
            val u = unconfirmed.first()
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = AnOrange.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, AnOrange),
                modifier = Modifier.fillMaxWidth().clickable {
                    confirmTarget = u
                    showLogSheet = true
                },
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Filled.LocalGasStation, null, tint = AnOrange, modifier = Modifier.size(18.dp))
                    Text(
                        "Confirm Auto-Refill (+${u.postFillBars - u.preFillBars} bars @ ${u.odometerKm.toInt()} km)",
                        color = AnOrange,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Filled.ChevronRight, null, tint = AnOrange, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(scroll)
                .padding(bottom = 28.dp)
        ) {
            when (tab) {
                AnalyticsTab.MILEAGE -> MileageTab(
                    segments = segments,
                    avgMileage = avgMileage,
                    exactMileage = exactMileage,
                    clusterMileage = clusterMileage,
                )
                AnalyticsTab.FUEL -> FuelTab(
                    refills = refills,
                    hasFuel = hasFuel,
                    fuelPct = fuelPct,
                    tankLiters = tankLiters,
                    estRange = estRange,
                    projRefill = projRefill,
                    live = live,
                    monthCost = monthCost,
                    costPerKm = costPerKm,
                    lastKnownAt = lastKnownAt,
                    onOpenReport = { showFuelReport = true },
                    onEditRefill = { r ->
                        confirmTarget = r
                        showLogSheet = true
                    },
                )
                AnalyticsTab.RIDES -> RidesTipsTab(
                    allRides = allRides,
                    weekRides = weekRides,
                    todayEpoch = todayEpoch,
                    todayKm = todayKm,
                    weeklyKm = weeklyKm,
                    weeklySec = weeklySec,
                    co2Saved = co2Saved,
                    tips = tips,
                    ecoScore = ecoScore,
                    topSpeed = topSpeed,
                    avgSpeed = avgSpeed,
                    ecoZone = ecoZone,
                    cruiseZone = cruiseZone,
                    powerZone = powerZone,
                    idlePct = idlePct,
                    harshBrakes = harshBrakes,
                    smoothAccel = smoothAccel,
                    serviceRemainingKm = servicePred.remainingKm,
                    serviceDays = servicePred.estimatedDays,
                    serviceTier = servicePred.tierLabel,
                    odoKm = odoKm,
                    batteryV = telemetry.batteryVoltage?.toFloat(),
                    rpm = telemetry.engineRpm,
                    fuelBars = telemetry.fuelBars,
                    documents = documents,
                    onRideClick = { selectedRideId = it },
                    onTipsClick = { showTipsDialog = true },
                    onTelematicsClick = { showTelematicsDialog = true },
                    onDocumentClick = openDocPicker,
                    thumbnail = routeThumbnail,
                )
            }
        }
    }

    if (showLogSheet) {
        LogFillUpSheet(
            existing = confirmTarget,
            defaultOdoKm = odoKm,
            defaultFuelBars = fuelBars,
            onDismiss = { showLogSheet = false },
            onSave = { entity ->
                scope.launch {
                    val prev = confirmTarget
                    if (prev != null) dao.updateRefill(prev, entity) else dao.insertRefill(entity)
                    showLogSheet = false
                }
            },
            onDelete = { entity ->
                scope.launch {
                    dao.deleteRefill(entity)
                    showLogSheet = false
                }
            },
        )
    }

    if (showHistoryDialog) {
        HistoryAndBackupDialog(
            refills = refills,
            onExport = { exportLauncher.launch("jupiter_analytics_backup.json") },
            onExportCsv = { csvExportLauncher.launch("TVS_Ride_Summary.csv") },
            onImport = { importLauncher.launch(arrayOf("application/json")) },
            onEdit = { r ->
                showHistoryDialog = false
                confirmTarget = r
                showLogSheet = true
            },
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
            text = {
                Text(
                    "Recorded ${allRides.size} ride sessions. Latest Eco Score: ${ecoScore ?: "—"}/100, " +
                        "Harsh Brakes: ${harshBrakes ?: "—"}."
                )
            },
            confirmButton = { TextButton(onClick = { showTelematicsDialog = false }) { Text("OK") } }
        )
    }
}

@Composable
private fun AnalyticsTabBar(selected: AnalyticsTab, onSelect: (AnalyticsTab) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AnSub)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AnalyticsTab.values().forEach { t ->
            val active = t == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) AnBlue else Color.Transparent)
                    .clickable { onSelect(t) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    t.label,
                    color = if (active) Color.White else AnMuted,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
