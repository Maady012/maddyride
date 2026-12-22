package dev.tvsopen.analytics

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Full-screen history, backup and restore dialog opened from the sync pill. */
@Composable
internal fun HistoryAndBackupDialog(
    refills: List<RefillEntity>,
    onExport: () -> Unit,
    onExportCsv: () -> Unit,
    onImport: () -> Unit,
    onEdit: (RefillEntity) -> Unit,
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
                Text("Tap the pencil on a fill-up to edit it", color = TextMuted, fontSize = 11.sp)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(refills, key = { it.id }) { r ->
                        Surface(shape = RoundedCornerShape(12.dp), color = SubTileBg, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("${fmt.format(Date(r.timestamp))} • ${if (r.isFullTank) "Full Tank" else "Partial (+${r.postFillBars - r.preFillBars} bars)"}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Text("${String.format(Locale.US, "%.2f", r.liters)} L • ₹${r.costInr.toInt()} @ ${r.odometerKm.toInt()} km", color = TextMuted, fontSize = 12.sp)
                                }
                                IconButton(onClick = { onEdit(r) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Filled.Edit, contentDescription = "Edit fill-up", tint = PrimaryBlue, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Monthly and daily ride summary as CSV for a spreadsheet app. */
internal fun buildMonthlyDailyCsv(rides: List<RideSessionEntity>): String {
    val sb = StringBuilder()
    val monthFmt = SimpleDateFormat("yyyy-MM", Locale.US)
    val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    sb.appendLine("MONTHLY SUMMARY")
    sb.appendLine("Month,Rides,Total Distance (km),Moving (min),Idle (min),Avg Speed (km/h),Top Speed (km/h),Est Fuel (L),Est Cost (INR),Avg Eco Score,ISG Saved (s),Harsh Brakes")
    val byMonth = rides.groupBy { monthFmt.format(Date(it.startTimeMs)) }.toSortedMap(reverseOrder())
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
    val byDay = rides.groupBy { dayFmt.format(Date(it.startTimeMs)) }.toSortedMap(reverseOrder())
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
