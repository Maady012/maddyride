package dev.tvsopen.analytics

import android.content.Intent
import android.graphics.Color as AndroidColor
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polyline
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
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
fun RideDetailScreen(rideId: Long, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { AnalyticsDatabase.get(ctx).dao() }
    val data by dao.observeRideWithWaypoints(rideId).collectAsState(initial = null)
    val fmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.US) }

    Scaffold(
        containerColor = BgOled,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgOled, titleContentColor = Color.White),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                title = {
                    val title = data?.ride?.let { fmt.format(Date(it.startTimeMs)) } ?: "Ride Details"
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                actions = {
                    val wps = data?.waypoints.orEmpty()
                    if (wps.isNotEmpty()) {
                        IconButton(onClick = {
                            val end = wps.last()
                            val uri = Uri.parse("geo:${end.latitude},${end.longitude}?q=${end.latitude},${end.longitude}(Ride+End)")
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, uri))
                        }) {
                            Icon(Icons.Filled.Map, contentDescription = "Open Endpoints in Maps", tint = PrimaryBlue)
                        }
                    }
                }
            )
        }
    ) { padding ->
        val rideWithWps = data
        if (rideWithWps == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("Loading r...", color = TextMuted)
            }
            return@Scaffold
        }

        val r = rideWithWps.ride
        val wps = rideWithWps.waypoints

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Hero Map Trace Card
            if (wps.size >= 2) {
                AndroidView(
                    factory = { context ->
                        Configuration.getInstance().userAgentValue = context.packageName
                        MapView(context).apply {
                            setTileSource(TileSourceFactory.MAPNIK)
                            setMultiTouchControls(true)
                            @Suppress("DEPRECATION")
                            setBuiltInZoomControls(false)
                            controller.setZoom(15.0)
                        }
                    },
                    update = { mapView ->
                        mapView.overlays.clear()
                        val pts = wps.map { GeoPoint(it.latitude, it.longitude) }
                        for (i in 0 until wps.size - 1) {
                            val a = wps[i]
                            val b = wps[i + 1]
                            val color = when {
                                b.isHarshBrake -> AndroidColor.parseColor("#EF4444")
                                b.speedKmh > 60f -> AndroidColor.parseColor("#F59E0B")
                                b.speedKmh >= 45f -> AndroidColor.parseColor("#0A66FF")
                                else -> AndroidColor.parseColor("#22C55E")
                            }
                            val seg = Polyline().apply {
                                setPoints(listOf(GeoPoint(a.latitude, a.longitude), GeoPoint(b.latitude, b.longitude)))
                                outlinePaint.color = color
                                outlinePaint.strokeWidth = 10f
                            }
                            mapView.overlays.add(seg)
                        }
                        val box = BoundingBox.fromGeoPoints(pts)
                        mapView.post {
                            runCatching { mapView.zoomToBoundingBox(box, true, 60) }
                        }
                        mapView.invalidate()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(250.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
            } else {
                RouteTraceCanvas(wps)
            }

            // 4-Tile Ride Metrics Grid
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailMetricTile(Modifier.weight(1f), "Distance", "${String.format(Locale.US, "%.1f", r.distanceKm)} km")
                DetailMetricTile(Modifier.weight(1f), "Moving / Idle", "${r.movingSec / 60}m / ${r.idleSec / 60}m")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailMetricTile(Modifier.weight(1f), "Avg / Top Speed", "${String.format(Locale.US, "%.1f", r.avgSpeedKmh)} / ${r.topSpeedKmh} km/h")
                DetailMetricTile(Modifier.weight(1f), "Est. Fuel Used", "${String.format(Locale.US, "%.2f", r.estimatedFuelLiters)}L • ₹${r.estimatedCostInr.toInt()}")
            }

            // Per-Ride Behavior & Eco Card
            Surface(shape = RoundedCornerShape(16.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("Per-Ride Behavior & Eco", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text("Eco Score: ${r.ecoScore} / 100", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                        Canvas(Modifier.size(52.dp)) {
                            drawArc(SubTileBg, 135f, 270f, false, style = Stroke(7.dp.toPx(), cap = StrokeCap.Round))
                            drawArc(EcoGreen, 135f, (r.ecoScore.coerceIn(0, 100) / 100f) * 270f, false, style = Stroke(7.dp.toPx(), cap = StrokeCap.Round))
                        }
                    }
                    Text("Eco (${r.ecoPct.toInt()}%) | Cruise (${r.cruisePct.toInt()}%) | Power (${r.powerPct.toInt()}%)", color = TextMuted, fontSize = 11.sp)
                    Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))) {
                        Box(Modifier.weight(max(1f, r.ecoPct)).fillMaxHeight().background(EcoGreen))
                        Box(Modifier.weight(max(1f, r.cruisePct)).fillMaxHeight().background(PrimaryBlue))
                        Box(Modifier.weight(max(1f, r.powerPct)).fillMaxHeight().background(PowerOrange))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailMetricTile(Modifier.weight(1f), "Smooth Accel", "${r.smoothAccelPct.toInt()}%")
                        DetailMetricTile(Modifier.weight(1f), "ISG Idle Saved", "${r.isgActiveSec}s")
                        DetailMetricTile(Modifier.weight(1f), "Harsh Brakes", "${r.harshBrakeCount}")
                    }
                }
            }

            // Full Overview Cluster Snapshot
            Surface(shape = RoundedCornerShape(16.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Cluster Overview Snapshot", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailMetricTile(
                            Modifier.weight(1f),
                            "Fuel Bars",
                            if (r.startFuelBars != null && r.endFuelBars != null) "${r.startFuelBars} → ${r.endFuelBars} / 8" else "—",
                        )
                        DetailMetricTile(
                            Modifier.weight(1f),
                            "Cluster km/L",
                            r.clusterAvgKmpl?.let { "$it km/L" } ?: "—",
                        )
                        DetailMetricTile(
                            Modifier.weight(1f),
                            "DTE",
                            r.clusterDteKm?.let { "$it km" } ?: "—",
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailMetricTile(
                            Modifier.weight(1f),
                            "Battery",
                            if (r.startBatteryV != null && r.endBatteryV != null) {
                                "${String.format(Locale.US, "%.1f", r.startBatteryV)}→${String.format(Locale.US, "%.1f", r.endBatteryV)}V"
                            } else "—",
                        )
                        DetailMetricTile(
                            Modifier.weight(1f),
                            "Engine Temp",
                            r.peakEngineTempC?.let { "${it}°C" } ?: r.peakEngineTempStatus,
                        )
                        DetailMetricTile(
                            Modifier.weight(1f),
                            "Max RPM",
                            r.maxEngineRpm?.let { "$it" } ?: "—",
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailMetricTile(
                            Modifier.weight(1f),
                            "Avg Throttle",
                            r.avgThrottlePct?.let { "${it.toInt()}%" } ?: "—",
                        )
                        DetailMetricTile(
                            Modifier.weight(1f),
                            "0–60 km/h",
                            r.timeTo60Sec?.let { "${String.format(Locale.US, "%.1f", it)}s" } ?: "—",
                        )
                        DetailMetricTile(
                            Modifier.weight(1f),
                            "Trip F",
                            r.tripFMeters?.let { "${String.format(Locale.US, "%.1f", it / 1000f)} km" } ?: "—",
                        )
                    }
                    val flags = buildList {
                        if (r.serviceDue) add("Service Due")
                        if (r.milOn) add("MIL On" + (r.milBlinkCode?.let { " (#$it)" } ?: ""))
                        if (r.sideStandTriggered) add("Side Stand")
                    }
                    if (flags.isNotEmpty()) {
                        Text("Cluster Flags: ${flags.joinToString(" • ")}", color = PowerOrange, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Cluster & Odometer Card
            Surface(shape = RoundedCornerShape(16.dp), color = CardBg, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Cluster & Odometer", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailMetricTile(Modifier.weight(1f), "Odometer", "${r.startOdometerKm.toInt()} -> ${r.endOdometerKm.toInt()} km")
                        val bat = if (r.startBatteryV != null && r.endBatteryV != null) "${r.startBatteryV}V -> ${r.endBatteryV}V" else "—"
                        DetailMetricTile(Modifier.weight(1f), "Battery", bat)
                        DetailMetricTile(Modifier.weight(1f), "Engine Temp", r.peakEngineTempStatus)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMetricTile(modifier: Modifier, label: String, value: String) {
    Surface(shape = RoundedCornerShape(10.dp), color = SubTileBg, modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(label, color = TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(value, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
