package dev.tvsopen.analytics

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max

private val MapBg = Color(0xFF11141A)
private val GridLine = Color(0xFF1E2430)
private val EcoColor = Color(0xFF22C55E)
private val CruiseColor = Color(0xFF3B82F6)
private val PowerColor = Color(0xFFF59E0B)
private val HarshRed = Color(0xFFEF4444)

data class NormalizedPoint(
    val x: Float,
    val y: Float,
    val speedKmh: Float,
    val isHarshBrake: Boolean
)

/**
 * Normalizes GPS waypoints to Canvas coordinates with [padding],
 * guarding against division-by-zero on single or stationary points.
 */
fun normalizeWaypoints(
    waypoints: List<RideWaypointEntity>,
    width: Float,
    height: Float,
    padding: Float
): List<NormalizedPoint> {
    if (waypoints.isEmpty() || width <= 0f || height <= 0f) return emptyList()
    val minLat = waypoints.minOf { it.latitude }
    val maxLat = waypoints.maxOf { it.latitude }
    val minLon = waypoints.minOf { it.longitude }
    val maxLon = waypoints.maxOf { it.longitude }

    val usableW = max(1f, width - 2f * padding)
    val usableH = max(1f, height - 2f * padding)
    val lonSpan = maxLon - minLon
    val latSpan = maxLat - minLat

    return waypoints.map { wp ->
        val nx = if (lonSpan < 1e-7) width / 2f else padding + ((wp.longitude - minLon) / lonSpan).toFloat() * usableW
        val ny = if (latSpan < 1e-7) height / 2f else height - padding - ((wp.latitude - minLat) / latSpan).toFloat() * usableH
        NormalizedPoint(nx, ny, wp.speedKmh, wp.isHarshBrake)
    }
}

fun speedZoneColor(speedKmh: Float): Color = when {
    speedKmh <= 50f -> EcoColor
    speedKmh <= 65f -> CruiseColor
    else -> PowerColor
}

@Composable
fun RouteTraceCanvas(waypoints: List<RideWaypointEntity>, modifier: Modifier = Modifier) {
    if (waypoints.size < 2) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MapBg,
            border = BorderStroke(1.dp, GridLine),
            modifier = modifier.fillMaxWidth().height(160.dp)
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Filled.LocationOff, null, tint = Color(0xFF9CA3AF), modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(8.dp))
                Text("GPS trace unavailable for this ride", color = Color.White, fontSize = 14.sp)
                Text("All BLE odometer, speed & eco metrics are still recorded.", color = Color(0xFF9CA3AF), fontSize = 12.sp)
            }
        }
        return
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MapBg,
            border = BorderStroke(1.dp, GridLine),
            modifier = Modifier.fillMaxWidth().height(240.dp)
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val cols = 6
                val rows = 4
                for (c in 1 until cols) {
                    val x = size.width * c / cols
                    drawLine(GridLine, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                }
                for (r in 1 until rows) {
                    val y = size.height * r / rows
                    drawLine(GridLine, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                }

                val pts = normalizeWaypoints(waypoints, size.width, size.height, 24.dp.toPx())
                for (i in 1 until pts.size) {
                    val p0 = pts[i - 1]
                    val p1 = pts[i]
                    drawLine(
                        color = speedZoneColor(p1.speedKmh),
                        start = Offset(p0.x, p0.y),
                        end = Offset(p1.x, p1.y),
                        strokeWidth = 4.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }

                pts.forEach { p ->
                    if (p.isHarshBrake) {
                        drawCircle(HarshRed, radius = 4.5.dp.toPx(), center = Offset(p.x, p.y))
                    }
                }

                val start = pts.first()
                val end = pts.last()
                drawCircle(EcoColor, radius = 7.dp.toPx(), center = Offset(start.x, start.y))
                drawCircle(Color.White, radius = 7.dp.toPx(), center = Offset(start.x, start.y), style = Stroke(2.dp.toPx()))
                drawCircle(CruiseColor, radius = 7.dp.toPx(), center = Offset(end.x, end.y))
                drawCircle(Color.White, radius = 7.dp.toPx(), center = Offset(end.x, end.y), style = Stroke(2.dp.toPx()))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            LegendDot(EcoColor, "Eco (1–50)")
            LegendDot(CruiseColor, "Cruise (51–65)")
            LegendDot(PowerColor, "Power (>65)")
            LegendDot(HarshRed, "Harsh Brake")
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(label, color = Color(0xFF9CA3AF), fontSize = 10.sp)
    }
}

@Composable
fun MiniRouteThumbnail(waypoints: List<RideWaypointEntity>, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MapBg,
        border = BorderStroke(1.dp, GridLine),
        modifier = modifier.size(56.dp)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val pts = normalizeWaypoints(waypoints, size.width, size.height, 8.dp.toPx())
            if (pts.size >= 2) {
                for (i in 1 until pts.size) {
                    drawLine(
                        color = speedZoneColor(pts[i].speedKmh),
                        start = Offset(pts[i - 1].x, pts[i - 1].y),
                        end = Offset(pts[i].x, pts[i].y),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            } else {
                drawCircle(EcoColor.copy(alpha = 0.5f), radius = 4.dp.toPx(), center = Offset(size.width / 2f, size.height / 2f))
            }
        }
    }
}
