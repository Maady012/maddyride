package dev.tvsopen.prefs

import android.content.Context

/**
 * Local on/off switches for features that are still being proven on the road.
 *
 * A flag can be flipped without a new APK, and a feature that misbehaves can be
 * switched off while keeping its data. Flags are read at composition time, so
 * the value must not be cached across app restarts.
 */
object FeatureFlags {
    private const val PREFS = "feature_flags"

    /** Guided full-tank calibration, replacing the assumed 0.85 L per bar. */
    const val FUEL_CALIBRATION_WIZARD = "fuel_calibration_wizard"

    data class Flag(
        val key: String,
        val label: String,
        val description: String,
        val default: Boolean,
    )

    val all: List<Flag> = listOf(
        Flag(
            FUEL_CALIBRATION_WIZARD,
            "Guided fuel calibration",
            "Measure your real litres-per-bar from a full tank instead of the 0.85 L assumption",
            default = false,
        ),
    )

    fun isEnabled(ctx: Context, key: String): Boolean {
        val fallback = all.firstOrNull { it.key == key }?.default ?: false
        return prefs(ctx).getBoolean(key, fallback)
    }

    fun setEnabled(ctx: Context, key: String, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(key, enabled).apply()
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
