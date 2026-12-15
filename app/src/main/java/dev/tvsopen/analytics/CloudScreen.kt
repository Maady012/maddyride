package dev.tvsopen.analytics

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import dev.tvsopen.session.Session
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val CloudBg = Color(0xFF0D0F12)
private val CloudCard = Color(0xFF1A1D24)
private val CloudSub = Color(0xFF222630)
private val CloudBorder = Color(0xFF2A2F3A)
private val CloudBlue = Color(0xFF0A66FF)
private val CloudGreen = Color(0xFF22C55E)
private val CloudOrange = Color(0xFFF59E0B)
private val CloudMuted = Color(0xFF9CA3AF)

@Composable
fun CloudScreen(onBack: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { TvsCloudApi.init(ctx) }

    val snapshot by TvsCloudApi.snapshotFlow.collectAsState()
    val supabaseState by CloudSyncManager.stateFlow.collectAsState()
    val isSupabaseSyncing by CloudSyncManager.isSyncingFlow.collectAsState()
    val liveTelemetry by Session.telemetry.collectAsState()

    var mobile by remember { mutableStateOf("") }
    var otp by remember { mutableStateOf("") }
    var otpSent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CloudBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column {
                Text("TVS Cloud", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                val sub = snapshot?.let { s ->
                    val loc = listOf(s.session.cityName, s.session.stateName).filter { it.isNotBlank() }.joinToString(", ")
                    if (loc.isNotBlank()) "${s.session.fullName} • $loc" else s.session.fullName
                } ?: "Sign in with TVS mobile + OTP"
                Text(sub, color = CloudMuted, fontSize = 12.sp)
                }
            }
            if (snapshot != null) {
                Row {
                    IconButton(
                        onClick = {
                            busy = true
                            statusMsg = null
                            scope.launch {
                                TvsCloudApi.refreshAll(ctx)
                                    .onSuccess { statusMsg = "Refreshed from TVS server" }
                                    .onFailure { statusMsg = it.message }
                                busy = false
                            }
                        },
                        enabled = !busy,
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = CloudBlue, strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = CloudBlue)
                        }
                    }
                    IconButton(
                        onClick = {
                            TvsCloudApi.signOut(ctx)
                            otp = ""
                            otpSent = false
                            statusMsg = "Signed out of TVS Connect"
                        },
                        enabled = !busy,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign Out", tint = CloudMuted)
                    }
                }
            }
        }

        if (statusMsg != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CloudBlue.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, CloudBlue.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(statusMsg!!, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
            }
        }

        if (snapshot == null) {
            // TVS Mobile + OTP Login Card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CloudCard,
                border = BorderStroke(1.dp, CloudBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("TVS Connect Login", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(
                        "Pulls your scooter VIN, cloud odometer, dealer service history, and past rides directly from TVS servers.",
                        color = CloudMuted,
                        fontSize = 12.sp,
                    )
                    OutlinedTextField(
                        value = mobile,
                        onValueChange = { mobile = it.filter { ch -> ch.isDigit() }.take(10) },
                        label = { Text("10-digit Mobile (+91)") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = CloudBlue,
                            unfocusedBorderColor = CloudBorder,
                            focusedLabelColor = CloudBlue,
                            unfocusedLabelColor = CloudMuted,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (otpSent) {
                        OutlinedTextField(
                            value = otp,
                            onValueChange = { otp = it.filter { ch -> ch.isDigit() }.take(6) },
                            label = { Text("Enter SMS OTP") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = CloudGreen,
                                unfocusedBorderColor = CloudBorder,
                                focusedLabelColor = CloudGreen,
                                unfocusedLabelColor = CloudMuted,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                busy = true
                                statusMsg = null
                                scope.launch {
                                    TvsCloudApi.sendOtp(mobile)
                                        .onSuccess {
                                            otpSent = true
                                            statusMsg = it
                                        }
                                        .onFailure { statusMsg = it.message }
                                    busy = false
                                }
                            },
                            enabled = !busy && mobile.length == 10,
                            border = BorderStroke(1.dp, CloudBorder),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (otpSent) "Resend OTP" else "Send OTP", color = Color.White)
                        }
                        if (otpSent) {
                            Button(
                                onClick = {
                                    busy = true
                                    statusMsg = null
                                    scope.launch {
                                        TvsCloudApi.verifyOtpAndFetchAll(ctx, mobile, otp)
                                            .onSuccess { statusMsg = "Synced all TVS server data" }
                                            .onFailure { statusMsg = it.message }
                                        busy = false
                                    }
                                },
                                enabled = !busy && otp.length >= 4,
                                colors = ButtonDefaults.buttonColors(containerColor = CloudBlue),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (busy) "Verifying..." else "Verify & Sync", color = Color.White)
                            }
                        }
                    }
                }
            }
        } else {
            val snap = snapshot!!
            val vehicle = snap.vehicle
            val overview = snap.overview

            // 1. Scooter Profile & Server Metrics Card
            if (vehicle != null) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CloudCard,
                    border = BorderStroke(1.dp, CloudBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.AutoMirrored.Filled.DirectionsBike, null, tint = CloudGreen, modifier = Modifier.size(20.dp))
                                Column {
                                    Text(vehicle.series, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text("VIN: ${vehicle.frameNo}", color = CloudMuted, fontSize = 11.sp)
                                }
                            }
                            Surface(shape = RoundedCornerShape(8.dp), color = CloudSub) {
                                Text(
                                    "ID ${vehicle.vehicleId}",
                                    color = CloudMuted,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            CloudStatCol("CLOUD ODO", overview?.let { "${String.format(Locale.US, "%.1f", it.odometerKm)} km" } ?: "—", Color.White)
                            CloudStatCol("AVG MILEAGE", overview?.let { "${String.format(Locale.US, "%.1f", it.avgMileage)} km/L" } ?: "—", CloudGreen)
                            CloudStatCol("LAST FUEL", overview?.let { "${it.lastFuelBars} / 8 bars" } ?: "—", Color.White)
                        }

                        if (overview != null) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CloudMiniTile(Modifier.weight(1f), "Top Speed", "${overview.topSpeedKmh} km/h")
                                CloudMiniTile(Modifier.weight(1f), "Avg Speed", "${overview.avgSpeedKmh.toInt()} km/h")
                                CloudMiniTile(Modifier.weight(1f), "Top RPM", "${overview.topRpm}")
                                CloudMiniTile(Modifier.weight(1f), "CO₂", "${overview.co2SavedKg} kg")
                            }
                        }
                    }
                }
            }

            // 2. Dealer Service History Card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CloudCard,
                border = BorderStroke(1.dp, CloudBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Build, null, tint = CloudOrange, modifier = Modifier.size(18.dp))
                        Text("Dealer Service History (${snap.serviceHistory.size})", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                    if (snap.serviceHistory.isEmpty()) {
                        Text("No dealer service records returned.", color = CloudMuted, fontSize = 12.sp)
                    } else {
                        snap.serviceHistory.forEach { rec ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = CloudSub,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(rec.serviceType, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = CloudGreen.copy(alpha = 0.16f),
                                        ) {
                                            Text(
                                                rec.status,
                                                color = CloudGreen,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        "${rec.closedDate.take(10)} • ${rec.odometerKm} km • Jobcard #${rec.jobcardId}",
                                        color = CloudMuted,
                                        fontSize = 12.sp,
                                    )
                                    Text(rec.dealerName, color = CloudMuted, fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    val liveOdo = liveTelemetry.odometerKm?.toFloat() ?: 0f
                    val savedOdo = dev.tvsopen.prefs.RidePrefs.load(ctx).lastOdometerKm
                    val bestOdo = max(max(liveOdo, savedOdo), overview?.odometerKm?.toFloat() ?: 0f)
                    val plan = TvsCloudApi.computeNextServicePlan(bestOdo, snap.serviceHistory)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CloudGreen.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, CloudGreen.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val dueText = buildString {
                                append("${plan.remainingKm} km")
                                plan.daysRemaining?.let { d ->
                                    append(if (d <= 0L) " • Due now!" else " or ${d}d left")
                                }
                            }
                            val isUrgent = (plan.daysRemaining ?: 999L) <= 14L || plan.remainingKm <= 300
                            val accent = if (isUrgent) CloudOrange else CloudGreen
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Next: ${plan.nextServiceLabel}", color = accent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(dueText, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            }
                            Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)).background(CloudSub)) {
                                Box(Modifier.fillMaxWidth(plan.progress.coerceIn(0.03f, 1f)).fillMaxHeight().background(accent))
                            }
                            Text(
                                "Odo: ${plan.effectiveOdoKm.toInt()} / ${plan.nextTargetKm} km" +
                                    (plan.nextDueDate?.let { " • Due by $it" } ?: "") +
                                    (plan.lastServiceLabel?.let { " • Last: $it (${plan.lastServiceOdoKm ?: 0} km)" } ?: ""),
                                color = CloudMuted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }

            // 3. TVS Cloud Rides (LastNRides)
            val cloudRides = overview?.rides ?: emptyList()
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CloudCard,
                border = BorderStroke(1.dp, CloudBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Route, null, tint = CloudBlue, modifier = Modifier.size(18.dp))
                        Text("TVS Server Rides (${cloudRides.size})", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                    if (cloudRides.isEmpty()) {
                        Text("No cloud rides recorded on TVS server yet.", color = CloudMuted, fontSize = 12.sp)
                    } else {
                        val fmt = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US) }
                        cloudRides.forEach { r ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = CloudSub,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            if (r.startMs > 0L) fmt.format(Date(r.startMs)) else "Ride #${r.travelId}",
                                            color = Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                        )
                                        Text(
                                            "${String.format(Locale.US, "%.1f", r.distanceKm)} km • ${String.format(Locale.US, "%.1f", r.avgMileage)} km/L",
                                            color = CloudGreen,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp,
                                        )
                                    }
                                    Text(
                                        "Top ${r.topSpeedKmh} km/h • Avg ${r.avgSpeedKmh.toInt()} km/h • Peak ${r.topRpm} RPM",
                                        color = CloudMuted,
                                        fontSize = 11.sp,
                                    )
                                    val totalMode = max(1L, r.ecoTimeMs + r.powerTimeMs).toFloat()
                                    val ecoW = max(0.05f, r.ecoTimeMs / totalMode)
                                    val pwrW = max(0.02f, r.powerTimeMs / totalMode)
                                    Row(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))) {
                                        Box(Modifier.weight(ecoW).fillMaxHeight().background(CloudGreen))
                                        Box(Modifier.weight(pwrW).fillMaxHeight().background(CloudOrange))
                                    }
                                    if (r.startLocation.isNotBlank()) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(Icons.Filled.LocationOn, null, tint = CloudMuted, modifier = Modifier.size(13.dp))
                                            Text(r.startLocation, color = CloudMuted, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Personal Supabase App Sync Card (always accessible)
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CloudCard,
            border = BorderStroke(1.dp, CloudBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.CloudDone, null, tint = CloudBlue, modifier = Modifier.size(20.dp))
                    Column {
                        Text(
                            if (supabaseState.isSignedIn) "App Backup • ${supabaseState.email}" else "App Backup (More tab)",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                        Text(
                            if (isSupabaseSyncing) "Syncing..." else supabaseState.status,
                            color = CloudMuted,
                            fontSize = 11.sp,
                        )
                    }
                }
                if (supabaseState.isSignedIn) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CloudBlue,
                        modifier = Modifier.clickable(enabled = !isSupabaseSyncing) {
                            scope.launch { CloudSyncManager.syncNow(ctx, force = true) }
                        },
                    ) {
                        Text(
                            if (isSupabaseSyncing) "..." else "Sync",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudStatCol(label: String, value: String, valueColor: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = CloudMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(value, color = valueColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CloudMiniTile(modifier: Modifier, label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = CloudSub,
        modifier = modifier,
    ) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = CloudMuted, fontSize = 10.sp)
            Spacer(Modifier.height(2.dp))
            Text(value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
