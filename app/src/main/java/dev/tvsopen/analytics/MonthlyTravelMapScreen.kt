package dev.tvsopen.analytics

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polyline
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max

private val MapBg = Color(0xFF0D0F12)
private val MapCard = Color(0xFF1A1D24)
private val MapSub = Color(0xFF222630)
private val MapBorder = Color(0xFF2A2F3A)
private val MapGreen = Color(0xFF22C55E)
private val MapBlue = Color(0xFF0A66FF)
private val MapOrange = Color(0xFFF59E0B)
private val MapMuted = Color(0xFF9CA3AF)

enum class TravelMapScope(val label: String) {
    DAILY("Daily"),
    MONTHLY("Monthly"),
    ALL("All Rides"),
}

internal fun buildGoogleMapsRouteUri(waypoints: List<RideWaypointEntity>): String? {
    if (waypoints.size < 2) return null
    val origin = "${waypoints.first().latitude},${waypoints.first().longitude}"
    val dest = "${waypoints.last().latitude},${waypoints.last().longitude}"
    val mid = if (waypoints.size > 2) {
        val step = max(1, (waypoints.size - 2) / 8)
        waypoints.subList(1, waypoints.size - 1)
            .filterIndexed { idx, _ -> idx % step == 0 }
            .take(8)
            .joinToString("|") { "${it.latitude},${it.longitude}" }
    } else {
        ""
    }
    return buildString {
        append("https://www.google.com/maps/dir/?api=1")
        append("&origin=").append(origin)
        append("&destination=").append(dest)
        if (mid.isNotBlank()) append("&waypoints=").append(mid)
        append("&travelmode=driving")
    }
}

@Composable
fun MonthlyTravelMapScreen(
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val dao = remember { AnalyticsDatabase.get(ctx).dao() }
    val allRides by dao.observeAllRides().collectAsState(initial = emptyList())

    var scopeMode by remember { mutableStateOf(TravelMapScope.MONTHLY) }
    var selectedMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var routeWaypoints by remember { mutableStateOf<List<List<RideWaypointEntity>>>(emptyList()) }

    val zone = remember { ZoneId.systemDefault() }
    val filteredRides = remember(allRides, scopeMode, selectedMonth, selectedDate) {
        when (scopeMode) {
            TravelMapScope.DAILY -> allRides.filter {
                Instant.ofEpochMilli(it.startTimeMs).atZone(zone).toLocalDate() == selectedDate
            }
            TravelMapScope.MONTHLY -> allRides.filter {
                YearMonth.from(Instant.ofEpochMilli(it.startTimeMs).atZone(zone)) == selectedMonth
            }
            TravelMapScope.ALL -> allRides
        }
    }

    LaunchedEffect(filteredRides) {
        routeWaypoints = filteredRides.map { r -> dao.getWaypointsForRideOnce(r.id) }
            .filter { it.size >= 2 }
    }

    val totalKm = filteredRides.sumOf { it.distanceKm.toDouble() }.toFloat()
    val totalSec = filteredRides.sumOf { it.durationSec }
    val totalIdleSec = filteredRides.sumOf { it.idleSec }
    val idlePct = if (totalSec > 0) (totalIdleSec * 100f / totalSec) else 0f
    val topSpeed = filteredRides.maxOfOrNull { it.topSpeedKmh } ?: 0
    val avgSpeed = if (filteredRides.isNotEmpty()) filteredRides.map { it.avgSpeedKmh }.average().toFloat() else 0f
    val avgEco = if (filteredRides.isNotEmpty()) filteredRides.map { it.ecoScore }.average().toInt() else 0
    val totalFuel = filteredRides.sumOf { it.estimatedFuelLiters.toDouble() }.toFloat()
    val totalCost = filteredRides.sumOf { it.estimatedCostInr.toDouble() }.toFloat()

    val periodLabel = remember(scopeMode, selectedMonth, selectedDate) {
        when (scopeMode) {
            TravelMapScope.DAILY -> selectedDate.format(DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US))
            TravelMapScope.MONTHLY -> selectedMonth.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))
            TravelMapScope.ALL -> "All Time"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MapBg),
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Text("Travel Map", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            if (scopeMode != TravelMapScope.ALL) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        if (scopeMode == TravelMapScope.DAILY) selectedDate = selectedDate.minusDays(1)
                        else selectedMonth = selectedMonth.minusMonths(1)
                    }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Prev", tint = Color.White)
                    }
                    Text(periodLabel, color = MapBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = {
                        if (scopeMode == TravelMapScope.DAILY) selectedDate = selectedDate.plusDays(1)
                        else selectedMonth = selectedMonth.plusMonths(1)
                    }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next", tint = Color.White)
                    }
                }
            }
        }

        // Scope Switcher: Daily | Monthly | All Rides
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TravelMapScope.entries.forEach { mode ->
                val selected = mode == scopeMode
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) MapBlue else MapCard,
                    border = BorderStroke(1.dp, if (selected) MapBlue else MapBorder),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { scopeMode = mode },
                ) {
                    Box(Modifier.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                        Text(
                            mode.label,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Extra Statistics Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MapCard,
            border = BorderStroke(1.dp, MapBorder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    MapStatCol("RIDES", "${filteredRides.size}", Color.White)
                    MapStatCol("DISTANCE", "${String.format(Locale.US, "%.1f", totalKm)} km", MapGreen)
                    MapStatCol("TIME", "${totalSec / 3600}h ${(totalSec % 3600) / 60}m", Color.White)
                    MapStatCol("TRAFFIC", "${totalIdleSec / 60}m (${idlePct.toInt()}%)", MapOrange)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    MapStatCol("TOP / AVG", "$topSpeed / ${avgSpeed.toInt()} km/h", Color.White)
                    MapStatCol("ECO SCORE", if (filteredRides.isNotEmpty()) "$avgEco" else "—", MapGreen)
                    MapStatCol("FUEL", "${String.format(Locale.US, "%.2f", totalFuel)} L", Color.White)
                    MapStatCol("COST", "₹${totalCost.toInt()}", Color.White)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // OpenStreetMap + 1-Tap Open in Google Maps
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            AndroidView(
                factory = { context ->
                    Configuration.getInstance().userAgentValue = context.packageName
                    MapView(context).apply {
                        setTileSource(TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        controller.setZoom(13.0)
                        controller.setCenter(GeoPoint(12.9716, 77.5946))
                    }
                },
                update = { mapView ->
                    mapView.overlays.clear()
                    val allPoints = mutableListOf<GeoPoint>()
                    val palette = listOf(
                        AndroidColor.parseColor("#22C55E"),
                        AndroidColor.parseColor("#0A66FF"),
                        AndroidColor.parseColor("#F59E0B"),
                        AndroidColor.parseColor("#EC4899"),
                        AndroidColor.parseColor("#06B6D4"),
                    )
                    routeWaypoints.forEachIndexed { idx, wps ->
                        val pts = wps.map { GeoPoint(it.latitude, it.longitude) }
                        allPoints.addAll(pts)
                        val line = Polyline().apply {
                            setPoints(pts)
                            outlinePaint.color = palette[idx % palette.size]
                            outlinePaint.strokeWidth = 9f
                        }
                        mapView.overlays.add(line)
                    }
                    if (allPoints.size >= 2) {
                        val box = BoundingBox.fromGeoPoints(allPoints)
                        mapView.post {
                            runCatching { mapView.zoomToBoundingBox(box, true, 80) }
                        }
                    }
                    mapView.invalidate()
                },
                modifier = Modifier.fillMaxSize(),
            )

            val latestWps = routeWaypoints.firstOrNull()
            if (latestWps != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MapBlue,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(14.dp)
                        .clickable {
                            val uriStr = buildGoogleMapsRouteUri(latestWps) ?: return@clickable
                            runCatching {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)))
                            }
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Map, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Text("Open Latest in Google Maps", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (routeWaypoints.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MapCard.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, MapBorder),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                ) {
                    Text(
                        "No GPS routes recorded for $periodLabel yet.\nConnect your scooter & ride to see your travel lines here.",
                        color = MapMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MapStatCol(label: String, value: String, valueColor: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = MapMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        Text(value, color = valueColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
