package dev.tvsopen.analytics

import android.content.Context
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

class FuelJumpDetector(
    private val ctx: Context? = null,
    private val dao: AnalyticsDao? = null
) {
    companion object {
        // Jupiter 125 cluster: six-bar gauge, 5.1 L tank (TVS manual).
        const val TANK_CAPACITY_LITERS = 5.1f
        const val TOTAL_BARS = 6
        const val LITERS_PER_BAR = 0.85f
        const val PCT_PER_BAR = 100f / 6f
        const val STABLE_DURATION_MS = 45_000L
        const val MIN_SPEED_KMH = 5.0f
        private const val PREFS = "fuel_jump_prefs"
    }

    var lastStableFuelBars: Int? = null
        private set
    var lastStableFuelPct: Float? = null
        private set

    private var ridingAboveMinSpeedSinceMs: Long? = null
    private val _autoRefillEvents = MutableSharedFlow<RefillEntity>(extraBufferCapacity = 4)
    val autoRefillEvents: SharedFlow<RefillEntity> = _autoRefillEvents

    init {
        ctx?.let {
            val sp = it.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (sp.contains("stable_bars")) {
                lastStableFuelBars = sp.getInt("stable_bars", 0)
                lastStableFuelPct = sp.getFloat("stable_pct", 0f)
            }
        }
    }

    /**
     * Pure evaluation for both live BLE and unit tests.
     * Returns a newly detected [RefillEntity] if `currentBars - lastStableFuelBars > 2`
     * after 45s of continuous riding at `speed > 5 km/h`.
     */
    fun onSample(
        currentBars: Int,
        currentPct: Float,
        speedKmh: Float,
        odometerKm: Float,
        nowMs: Long
    ): RefillEntity? {
        val clampedBars = currentBars.coerceIn(0, TOTAL_BARS)
        val clampedPct = currentPct.coerceIn(0f, 100f)

        if (speedKmh <= MIN_SPEED_KMH) {
            ridingAboveMinSpeedSinceMs = null
            return null
        }

        val startMs = ridingAboveMinSpeedSinceMs ?: run {
            ridingAboveMinSpeedSinceMs = nowMs
            return null
        }

        if (nowMs - startMs < STABLE_DURATION_MS) return null

        val prevBars = lastStableFuelBars
        val prevPct = lastStableFuelPct
        var detected: RefillEntity? = null

        if (prevBars != null && prevPct != null && (clampedBars - prevBars) > 2) {
            val deltaBars = clampedBars - prevBars
            detected = RefillEntity(
                timestamp = nowMs,
                odometerKm = odometerKm,
                liters = deltaBars * LITERS_PER_BAR,
                costInr = 0f,
                pricePerLiter = 0f,
                preFillBars = prevBars,
                postFillBars = clampedBars,
                preFillPct = prevPct,
                postFillPct = clampedPct,
                isFullTank = false,
                isAutoDetected = true,
                isConfirmed = false,
                notes = "Auto-detected +$deltaBars bars"
            )
            _autoRefillEvents.tryEmit(detected)
        }

        lastStableFuelBars = clampedBars
        lastStableFuelPct = clampedPct
        ridingAboveMinSpeedSinceMs = nowMs
        ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putInt("stable_bars", clampedBars)
            ?.putFloat("stable_pct", clampedPct)
            ?.apply()

        return detected
    }

    fun reset() {
        lastStableFuelBars = null
        lastStableFuelPct = null
        ridingAboveMinSpeedSinceMs = null
        ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.clear()?.apply()
    }

    suspend fun onSampleAndPersist(
        currentBars: Int,
        currentPct: Float,
        speedKmh: Float,
        odometerKm: Float,
        nowMs: Long = System.currentTimeMillis()
    ): RefillEntity? {
        val detected = onSample(currentBars, currentPct, speedKmh, odometerKm, nowMs)
        if (detected != null && dao != null) {
            dao.insertRefill(detected)
        }
        return detected
    }
}
