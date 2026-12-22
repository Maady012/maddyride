package dev.tvsopen.session

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Last known cluster values, persisted so a restarted process still has
 * something true to show.
 *
 * The dashboard used to blank out after the app was killed while parked: the
 * odometer, fuel bars, average economy and battery only existed in
 * [Session]'s in-memory [Telemetry], so a fresh process showed `—` until the
 * scooter was switched on again. These are the same values the cluster sent
 * last time, stored as a tiny snapshot and restored at app start. Momentary
 * fields (speed, RPM) are deliberately not restored.
 */
object LastTelemetryStore {
    private const val PREFS = "tvsride_last_telemetry"
    private const val KEY = "snapshot"
    private const val VERSION = "1"

    /** Values worth keeping while the scooter is off. */
    fun save(ctx: Context, t: Telemetry) {
        if (t.lastFrameAt <= 0L) return
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, encode(t))
            .apply()
    }

    fun load(ctx: Context): Telemetry? {
        val raw = ctx.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
        return decode(raw)
    }

    /** Stable fingerprint of the persistent values, without the frame clock. */
    fun signature(t: Telemetry): String = encode(t.copy(lastFrameAt = 0L))

    internal fun encode(t: Telemetry): String = listOf(
        VERSION,
        t.odometerKm?.let { it.toString() } ?: "",
        t.fuelBars?.toString() ?: "",
        t.topSpeedKmh?.toString() ?: "",
        t.averageSpeedKmh?.toString() ?: "",
        t.avgEconomyKmpl?.toString() ?: "",
        t.batteryVoltage?.toString() ?: "",
        t.tripStatus?.toString() ?: "",
        t.milOn?.let { if (it) "1" else "0" } ?: "",
        t.engineTempC?.toString() ?: "",
        t.softwareVersion ?: "",
        t.lastFrameAt.toString(),
    ).joinToString("|")

    internal fun decode(raw: String?): Telemetry? {
        if (raw.isNullOrBlank()) return null
        val p = raw.split("|")
        if (p.size != 12 || p[0] != VERSION) return null
        val at = p[11].toLongOrNull() ?: return null
        if (at <= 0L) return null
        return Telemetry(
            odometerKm = p[1].toDoubleOrNull(),
            fuelBars = p[2].toIntOrNull(),
            topSpeedKmh = p[3].toIntOrNull(),
            averageSpeedKmh = p[4].toIntOrNull(),
            avgEconomyKmpl = p[5].toIntOrNull(),
            batteryVoltage = p[6].toIntOrNull(),
            tripStatus = p[7].toIntOrNull(),
            milOn = p[8].takeIf { it.isNotEmpty() }?.let { it == "1" },
            engineTempC = p[9].toIntOrNull(),
            softwareVersion = p[10].takeIf { it.isNotEmpty() },
            lastFrameAt = at,
        )
    }
}

/**
 * Plain-English age of last-known data: "just now", "12 min ago", a clock
 * time today, or a date + time from earlier.
 */
fun formatLastUpdated(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (timestampMs <= 0L) return "unknown"
    val age = nowMs - timestampMs
    if (age in 0 until 60_000L) return "just now"
    if (age in 60_000L until 3_600_000L) return "${age / 60_000L} min ago"
    val sameDay = SimpleDateFormat("yyyyMMdd", Locale.US).run {
        format(Date(timestampMs)) == format(Date(nowMs))
    }
    return if (sameDay) {
        SimpleDateFormat("HH:mm", Locale.US).format(Date(timestampMs))
    } else {
        SimpleDateFormat("d MMM, HH:mm", Locale.US).format(Date(timestampMs))
    }
}
