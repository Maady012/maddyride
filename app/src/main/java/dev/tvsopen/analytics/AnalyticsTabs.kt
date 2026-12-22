package dev.tvsopen.analytics

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import dev.tvsopen.session.Telemetry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

private fun f1(v: Float): String = String.format(Locale.US, "%.1f", v)

private fun f1Str(v: Float?): String = if (v == null) "—" else f1(v)

/** Always-visible glance strip above the tabs: mileage, range, odometer. */
@Composable
internal fun GlanceStrip(
    displayMileage: Float?,
    mileageSource: String,
    hasFuel: Boolean,
    estRange: Int?,
    fuelPct: Float,
    live: Boolean,
    lastKnownAt: Long,
    odoKm: Float,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = AnCard,
        border = BorderStroke(1.dp, AnBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("MILEAGE", color = AnMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    displayMileage?.let { f1(it) } ?: "—",
                    color = if (displayMileage != null) AnGreen else Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(mileageSource, color = AnMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.width(1.dp).height(42.dp).background(AnBorder))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("EST. RANGE", color = AnMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (hasFuel && estRange != null) "~$estRange" else "—",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    when {
                        !hasFuel && lastKnownAt > 0L -> "no fuel reading"
                        !hasFuel -> "Offline"
                        estRange == null -> "log 2 fills for km"
                        !live -> "km • ${fuelPct.toInt()}% • last known"
                        else -> "km • ${fuelPct.toInt()}%"
                    },
                    color = AnMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(Modifier.width(1.dp).height(42.dp).background(AnBorder))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("ODOMETER", color = AnMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (odoKm > 0f) "${odoKm.toInt()}" else "—",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text("km total", color = AnMuted, fontSize = 11.sp)
            }
        }
    }
}

@Composable
internal fun MileageTab(
    segments: List<RefillSegmentResult>,
    avgMileage: Float?,
    exactMileage: Boolean,
    clusterMileage: Float?,
) {
    val valid = segments.filter { it.segmentMileageKmL != null }
    val last = valid.lastOrNull()
    val best = valid.maxOfOrNull { it.segmentMileageKmL!! }
    val worst = valid.minOfOrNull { it.segmentMileageKmL!! }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = AnCard,
            border = BorderStroke(1.dp, AnBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("REAL-WORLD MILEAGE", color = AnMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                avgMileage?.let { f1(it) } ?: "—",
                                color = if (avgMileage != null) AnGreen else Color.White,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text("km/L", color = AnMuted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp))
                        }
                    }
                    Badge(
                        when {
                            avgMileage != null && exactMileage -> "EXACT"
                            avgMileage != null -> "ESTIMATED"
                            clusterMileage != null -> "CLUSTER"
                            else -> "NO DATA"
                        },
                        when {
                            avgMileage != null && exactMileage -> AnGreen
                            avgMileage != null || clusterMileage != null -> AnOrange
                            else -> AnMuted
                        },
                    )
                }
                Text(
                    when {
                        avgMileage != null && exactMileage ->
                            "Tank-to-tank from full fills: litres pumped at the second fill are exactly what was burned."
                        avgMileage != null ->
                            "Estimated from the six-bar gauge (~0.85 L per bar). Log two full-tank fills in a row for an exact number."
                        clusterMileage != null ->
                            "Showing the cluster's economy (${clusterMileage.toInt()} km/L). Log 2 full-tank fills for your real km/L."
                        else ->
                            "No mileage data yet. Log fill-ups with odometer readings to unlock real-world km/L."
                    },
                    color = AnMuted,
                    fontSize = 12.sp,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCard(
                        Modifier.weight(1f),
                        "Last segment",
                        f1Str(last?.segmentMileageKmL),
                        when {
                            last == null -> "no fill yet"
                            last.isExact -> "exact km/L"
                            else -> "estimated km/L"
                        },
                        if (last != null) AnGreen else AnMuted,
                    )
                    MetricCard(
                        Modifier.weight(1f),
                        "Best",
                        f1Str(best),
                        "km/L",
                        if (best != null) AnGreen else AnMuted,
                    )
                    MetricCard(
                        Modifier.weight(1f),
                        "Worst",
                        f1Str(worst),
                        "km/L",
                        if (worst != null) AnOrange else AnMuted,
                    )
                }
            }
        }

        if (valid.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = AnCard,
                border = BorderStroke(1.dp, AnBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Efficiency Trend", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(
                        "km/L per fill-up, last ${minOf(6, valid.size)}",
                        color = AnMuted,
                        fontSize = 11.sp,
                    )
                    FuelSplineChart(valid.takeLast(6))
                }
            }
        }

        if (!exactMileage) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = AnCard,
                border = BorderStroke(1.dp, AnBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("How to get an exact mileage", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text("1. Fill the tank to full and save the fill-up with \"Full Tank\" on.", color = AnMuted, fontSize = 12.sp)
                    Text("2. Ride normally.", color = AnMuted, fontSize = 12.sp)
                    Text("3. Fill to full again and enter the pump litres and odometer.", color = AnMuted, fontSize = 12.sp)
                    Text("The app then divides the km ridden by the litres pumped — no gauge guesswork.", color = AnMuted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
internal fun FuelTab(
    refills: List<RefillEntity>,
    hasFuel: Boolean,
    fuelPct: Float,
    tankLiters: Float,
    estRange: Int?,
    projRefill: Int?,
    live: Boolean,
    monthCost: Float,
    costPerKm: Float?,
    lastKnownAt: Long,
    onOpenReport: () -> Unit,
    onEditRefill: (RefillEntity) -> Unit,
) {
    val recent = remember(refills) { refills.sortedByDescending { it.timestamp }.take(3) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = AnCard,
            border = BorderStroke(1.dp, AnBorder),
            modifier = Modifier.fillMaxWidth().clickable { onOpenReport() },
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.LocalGasStation, null, tint = AnGreen, modifier = Modifier.size(18.dp))
                        Column {
                            Text("Fuel & Tank", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(
                                (if (refills.size == 1) "1 fill-up" else "${refills.size} fill-ups") +
                                    " • tap for full report",
                                color = AnMuted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    Icon(Icons.Filled.ChevronRight, null, tint = AnMuted, modifier = Modifier.size(18.dp))
                }

                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            if (hasFuel) {
                                "Tank: ${f1(tankLiters)} / ${f1(AnalyticsCalculator.TANK_LITERS)} L" +
                                    if (!live) " (last known)" else ""
                            } else {
                                "Tank: — / ${f1(AnalyticsCalculator.TANK_LITERS)} L"
                            },
                            color = Color.White,
                            fontSize = 12.sp,
                        )
                        Text(
                            if (hasFuel) "${fuelPct.toInt()}%" else "—",
                            color = AnGreen,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(AnSub)) {
                        if (hasFuel) {
                            Box(
                                Modifier.fillMaxWidth((fuelPct / 100f).coerceIn(0.02f, 1f)).fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Brush.horizontalGradient(listOf(AnBlue, AnGreen)))
                            )
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCard(
                        Modifier.weight(1f),
                        "Est. range",
                        if (hasFuel && estRange != null) "~$estRange km" else "—",
                        when {
                            hasFuel && estRange != null -> if (live) "tank × mileage" else "last known"
                            hasFuel -> "needs fill-up mileage"
                            lastKnownAt > 0L -> "no fuel reading"
                            else -> "connect scooter"
                        },
                        if (hasFuel && estRange != null) AnGreen else AnMuted,
                    )
                    MetricCard(
                        Modifier.weight(1f),
                        "Until reserve",
                        if (hasFuel && projRefill != null) "~$projRefill km" else "—",
                        "0.8 L reserve kept",
                        if (hasFuel && projRefill != null) AnOrange else AnMuted,
                    )
                }

                val lastR = recent.firstOrNull()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "Last: " + (lastR?.let { "${f1(it.liters)} L • ₹${it.costInr.toInt()}" } ?: "—"),
                        color = AnMuted,
                        fontSize = 12.sp,
                    )
                    Text(
                        "Month: " + when {
                            monthCost <= 0f -> "—"
                            costPerKm != null -> "₹${monthCost.toInt()} (₹${f1(costPerKm)}/km)"
                            else -> "₹${monthCost.toInt()}"
                        },
                        color = AnMuted,
                        fontSize = 12.sp,
                    )
                }

                OutlinedButton(
                    onClick = onOpenReport,
                    border = BorderStroke(1.dp, AnBlue),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Open Full Fuel Report", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Text("Recent Fill-Ups", color = AnMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)

        if (recent.isEmpty()) {
            InfoCard("No fill-ups logged yet. Tap Fill-Up after filling at the pump — two full-tank fills give you an exact km/L number.")
        } else {
            recent.forEach { r -> FillRow(r, onEditRefill) }
        }
    }
}

@Composable
private fun FillRow(refill: RefillEntity, onEdit: (RefillEntity) -> Unit) {
    val fmt = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = AnCard,
        border = BorderStroke(1.dp, AnBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(fmt.format(Date(refill.timestamp)), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Badge(
                        if (refill.isFullTank) "FULL" else "PARTIAL",
                        if (refill.isFullTank) AnGreen else AnBlue,
                    )
                }
                Text(
                    "${String.format(Locale.US, "%.2f", refill.liters)} L • ₹${refill.costInr.toInt()}" +
                        (if (refill.pricePerLiter > 0f) " • ₹${f1(refill.pricePerLiter)}/L" else "") +
                        " • ${refill.odometerKm.toInt()} km",
                    color = AnMuted,
                    fontSize = 11.sp,
                )
                if (refill.notes.isNotBlank()) {
                    Text(refill.notes, color = AnMuted, fontSize = 11.sp)
                }
            }
            IconButton(onClick = { onEdit(refill) }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Edit, contentDescription = "Edit fill-up", tint = AnBlue, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun RidesTipsTab(
    allRides: List<RideSessionEntity>,
    weekRides: List<RideSessionEntity>,
    todayEpoch: Long,
    todayKm: Float,
    weeklyKm: Float,
    weeklySec: Int,
    co2Saved: Float,
    tips: List<RideSuggestion>,
    ecoScore: Int?,
    topSpeed: Int?,
    avgSpeed: Float,
    ecoZone: Float,
    cruiseZone: Float,
    powerZone: Float,
    idlePct: Float,
    harshBrakes: Int?,
    smoothAccel: Float?,
    serviceRemainingKm: Int,
    serviceDays: Int?,
    serviceTier: String,
    odoKm: Float,
    batteryV: Float?,
    rpm: Int?,
    fuelBars: Int?,
    documents: List<DocumentReminder>,
    onRideClick: (Long) -> Unit,
    onTipsClick: () -> Unit,
    onTelematicsClick: () -> Unit,
    onDocumentClick: (String) -> Unit,
    thumbnail: @Composable (Long) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = AnCard,
            border = BorderStroke(1.dp, AnBorder),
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
                                "Today ${f1(todayKm)} km • Week ${weeklyKm.toInt()} km (${h}h ${m}m)" +
                                    (if (co2Saved > 0f) " • ${f1(co2Saved)} kg CO₂" else "")
                            } else {
                                "Today ${f1(todayKm)} km • Auto-saves on key-off"
                            },
                            color = AnMuted,
                            fontSize = 11.sp,
                        )
                    }
                    WeeklyBarChart(weekRides, todayEpoch)
                }
            }
        }

        if (allRides.isEmpty()) {
            InfoCard("No rides recorded yet. Rides save automatically when the scooter key is switched off while connected.")
        } else {
            allRides.take(10).forEach { ride ->
                RideRow(ride, onRideClick, thumbnail)
            }
        }

        AllTimeDashboardCard(allRides)

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = AnCard,
            border = BorderStroke(1.dp, AnBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Riding Style", color = AnMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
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
                            color = AnMuted,
                            fontSize = 12.sp,
                        )
                    }
                    EcoArc(ecoScore ?: 0)
                }

                Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
                    Box(Modifier.weight(max(1f, ecoZone)).fillMaxHeight().background(AnGreen))
                    Box(Modifier.weight(max(1f, cruiseZone)).fillMaxHeight().background(AnBlue))
                    Box(Modifier.weight(max(1f, powerZone)).fillMaxHeight().background(AnOrange))
                }

                Text(
                    if (ecoScore != null) {
                        "Top ${topSpeed ?: 0} km/h • Avg ${f1(avgSpeed)} km/h • Idle ${String.format(Locale.US, "%.0f", idlePct)}% • Harsh ${harshBrakes ?: 0} • Smooth ${(smoothAccel ?: 0f).toInt()}%"
                    } else {
                        "Eco / Cruise / Power zones & braking stats appear after your first ride"
                    },
                    color = AnMuted,
                    fontSize = 11.sp,
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Driving Tips",
                        color = AnBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { onTipsClick() }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Telematics Log",
                        color = AnBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { onTelematicsClick() }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        if (tips.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = AnCard,
                border = BorderStroke(1.dp, AnBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Mileage Suggestions", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text("Built from your fill-ups and ride data", color = AnMuted, fontSize = 11.sp)
                    tips.forEach { t ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(t.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(t.detail, color = AnMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = AnCard,
            border = BorderStroke(1.dp, AnBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Documents", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text("Tap to set expiry", color = AnMuted, fontSize = 11.sp)
                }
                documents.forEach { d ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onDocumentClick(d.key) }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(d.label, color = Color.White, fontSize = 13.sp)
                        Text(
                            documentStatusText(d),
                            color = documentStatusColor(d.urgency),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = AnCard,
            border = BorderStroke(1.dp, AnBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Next Service", color = AnMuted, fontSize = 11.sp)
                    Text(
                        if (odoKm > 0f) {
                            "In $serviceRemainingKm km" + (serviceDays?.let { " (~${it}d)" } ?: "")
                        } else {
                            "Waiting for odometer"
                        },
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    Text(
                        if (odoKm > 0f) serviceTier else "Connect scooter",
                        color = if (odoKm > 0f) AnGreen else AnMuted,
                        fontSize = 11.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SubTile(Modifier.width(58.dp), "Batt", batteryV?.let { "${f1(it / 10f)}V" } ?: "—")
                    SubTile(Modifier.width(50.dp), "RPM", rpm?.let { "$it" } ?: "—")
                    SubTile(
                        Modifier.width(54.dp),
                        "Fuel",
                        fuelBars?.takeIf { it in 0..Telemetry.FUEL_BAR_MAX }?.let { "$it/${Telemetry.FUEL_BAR_MAX}" } ?: "—",
                    )
                }
            }
        }
    }
}

@Composable
private fun RideRow(
    ride: RideSessionEntity,
    onClick: (Long) -> Unit,
    thumbnail: @Composable (Long) -> Unit,
) {
    val rideFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.US) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = AnCard,
        border = BorderStroke(1.dp, AnBorder),
        modifier = Modifier.fillMaxWidth().clickable { onClick(ride.id) },
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            thumbnail(ride.id)
            Column(Modifier.weight(1f)) {
                Text(rideFmt.format(Date(ride.startTimeMs)), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text("${ride.durationSec / 60} min • ${ride.topSpeedKmh} / ${f1(ride.avgSpeedKmh)} km/h", color = AnMuted, fontSize = 11.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Surface(shape = RoundedCornerShape(8.dp), color = AnGreen.copy(alpha = 0.16f)) {
                    Text("${ride.ecoScore} Eco", color = AnGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text("${f1(ride.distanceKm)} km • ₹${ride.estimatedCostInr.toInt()}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.16f)) {
        Text(
            text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun MetricCard(
    modifier: Modifier,
    label: String,
    value: String,
    sub: String,
    valueColor: Color,
) {
    Surface(shape = RoundedCornerShape(12.dp), color = AnSub, modifier = modifier) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = AnMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, color = valueColor, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = AnMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SubTile(modifier: Modifier, label: String, value: String) {
    Surface(shape = RoundedCornerShape(10.dp), color = AnSub, modifier = modifier) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 8.dp)) {
            Text(label, color = AnMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(value, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun InfoCard(text: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = AnCard,
        border = BorderStroke(1.dp, AnBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(text, color = AnMuted, fontSize = 12.sp, modifier = Modifier.padding(14.dp))
    }
}

@Composable
private fun EcoArc(score: Int) {
    Canvas(Modifier.size(56.dp)) {
        drawArc(color = AnSub, startAngle = 135f, sweepAngle = 270f, useCenter = false, style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round))
        drawArc(color = AnGreen, startAngle = 135f, sweepAngle = (score.coerceIn(0, 100) / 100f) * 270f, useCenter = false, style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun FuelSplineChart(segments: List<RefillSegmentResult>) {
    val pts = segments.mapNotNull { it.segmentMileageKmL }
    if (pts.isEmpty()) return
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
            if (i == 0) {
                path.moveTo(p.x, p.y)
            } else {
                val prev = coords[i - 1]
                val cx = (prev.x + p.x) / 2f
                path.cubicTo(cx, prev.y, cx, p.y, p.x, p.y)
            }
        }
        drawPath(path, color = AnGreen, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        coords.forEachIndexed { i, p ->
            val exact = segments.filter { it.segmentMileageKmL != null }.getOrNull(i)?.isExact ?: false
            if (exact) {
                drawCircle(AnGreen, radius = 4.5.dp.toPx(), center = p)
            } else {
                drawCircle(AnCard, radius = 4.5.dp.toPx(), center = p)
                drawCircle(AnGreen, radius = 4.5.dp.toPx(), center = p, style = Stroke(2.dp.toPx()))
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
        totals.forEach { km ->
            val frac = (km / maxKm).coerceIn(0.12f, 1f)
            Box(
                Modifier.width(12.dp).height((36 * frac).dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (km > 20f) AnGreen else AnBlue)
            )
        }
    }
}

private fun documentStatusText(d: DocumentReminder): String = when (d.urgency) {
    ReminderUrgency.UNSET -> "Not set"
    ReminderUrgency.DUE -> "Expired ${-(d.daysLeft ?: 0L)}d ago"
    ReminderUrgency.SOON -> if (d.daysLeft == 0L) "Expires today" else "${d.daysLeft}d left"
    ReminderUrgency.OK -> "${d.daysLeft}d left"
}

private fun documentStatusColor(u: ReminderUrgency): Color = when (u) {
    ReminderUrgency.UNSET -> AnMuted
    ReminderUrgency.OK -> AnGreen
    ReminderUrgency.SOON, ReminderUrgency.DUE -> AnOrange
}
