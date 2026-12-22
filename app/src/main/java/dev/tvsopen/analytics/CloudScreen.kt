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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Refresh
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
import dev.tvsopen.prefs.RidePrefs
import dev.tvsopen.session.Session
import kotlinx.coroutines.launch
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

private fun Int.kmText(): String = String.format(Locale.US, "%,d", this)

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
                    val sub = snapshot?.session?.fullName?.takeIf { it.isNotBlank() }?.let { "Signed in as $it" }
                        ?: "Sign in with TVS mobile + OTP"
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
                Text(
                    statusMsg!!,
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(12.dp),
                )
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
                        "Sign in with your TVS Connect mobile number to see your dealer service records and when your next service is due.",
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
                                            .onSuccess { statusMsg = "Signed in to TVS Connect" }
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
            val historySorted = snap.serviceHistory.sortedWith(
                compareByDescending<TvsServiceRecord> { it.closedDate }.thenByDescending { it.jobcardId }
            )
            val lastClosed = historySorted.firstOrNull {
                it.status.equals("Closed", ignoreCase = true) && it.closedDate.isNotBlank()
            }

            val liveOdo = liveTelemetry.odometerKm?.toFloat() ?: 0f
            val savedOdo = RidePrefs.load(ctx).lastOdometerKm
            val bestOdo = max(max(liveOdo, savedOdo), snap.overview?.odometerKm?.toFloat() ?: 0f)
            val plan = TvsCloudApi.computeNextServicePlan(bestOdo, snap.serviceHistory)
            val days = plan.daysRemaining
            val overdue = plan.remainingKm <= 0 || (days != null && days <= 0)
            val soon = plan.remainingKm <= 300 || (days != null && days <= 14)
            val accent = if (overdue || soon) CloudOrange else CloudGreen
            val pill = when {
                overdue -> "DUE"
                soon -> "DUE SOON"
                else -> "ON TRACK"
            }

            // 1. Next Service
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CloudCard,
                border = BorderStroke(1.dp, CloudBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text("NEXT SERVICE", color = CloudMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(plan.nextServiceLabel, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }
                        Surface(shape = RoundedCornerShape(8.dp), color = accent.copy(alpha = 0.16f)) {
                            Text(
                                pill,
                                color = accent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Text(
                        if (plan.remainingKm <= 0) "Service due now" else "${plan.remainingKm.kmText()} km to go",
                        color = accent,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (plan.nextDueDate != null) {
                        val dueLine = when {
                            days == null -> "Due by ${plan.nextDueDate}"
                            days < 0L -> "Overdue by ${-days} days • was due ${plan.nextDueDate}"
                            days == 0L -> "Due today • ${plan.nextDueDate}"
                            else -> "Due by ${plan.nextDueDate} • $days days left"
                        }
                        Text(dueLine, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(CloudSub)) {
                        Box(
                            Modifier
                                .fillMaxWidth(plan.progress.coerceIn(0.03f, 1f))
                                .fillMaxHeight()
                                .background(accent)
                        )
                    }
                    Text(
                        "Odometer ${plan.effectiveOdoKm.toInt().kmText()} km • Next target ${plan.nextTargetKm.kmText()} km",
                        color = CloudMuted,
                        fontSize = 11.sp,
                    )
                }
            }

            // 2. Last Service
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CloudCard,
                border = BorderStroke(1.dp, CloudBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("LAST SERVICE", color = CloudMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    if (lastClosed != null) {
                        Text(lastClosed.serviceType, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(
                            "${lastClosed.closedDate.take(10)} • ${lastClosed.odometerKm.ifBlank { "—" }} km",
                            color = CloudMuted,
                            fontSize = 12.sp,
                        )
                        if (lastClosed.dealerName.isNotBlank()) {
                            Text(lastClosed.dealerName, color = CloudMuted, fontSize = 12.sp)
                        }
                        val extra = listOf(
                            "Job card #${lastClosed.jobcardId}",
                            lastClosed.status,
                            lastClosed.serviceMode,
                        ).filter { it.isNotBlank() }
                        Text(extra.joinToString(" • "), color = CloudMuted, fontSize = 11.sp)
                    } else {
                        Text("No dealer service record yet.", color = CloudMuted, fontSize = 12.sp)
                    }
                }
            }

            // 3. Service History (what has been done)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CloudCard,
                border = BorderStroke(1.dp, CloudBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Service History (${historySorted.size})",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                    if (historySorted.isEmpty()) {
                        Text("No dealer service records returned.", color = CloudMuted, fontSize = 12.sp)
                    } else {
                        historySorted.forEach { rec ->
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
                                        "${rec.closedDate.take(10)} • ${rec.odometerKm.ifBlank { "—" }} km • Job card #${rec.jobcardId}",
                                        color = CloudMuted,
                                        fontSize = 12.sp,
                                    )
                                    if (rec.dealerName.isNotBlank()) {
                                        Text(rec.dealerName, color = CloudMuted, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Personal Supabase App Sync Card (our own app backup, not TVS data)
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
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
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
