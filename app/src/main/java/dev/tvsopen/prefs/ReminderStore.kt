package dev.tvsopen.prefs

import android.content.Context
import dev.tvsopen.analytics.DocumentReminder
import dev.tvsopen.analytics.ReminderCalculator

/**
 * Document expiry dates (insurance / PUC / RC) and the once-a-day notification
 * marker. Stored in SharedPreferences so adding reminders needs no database
 * migration and cannot affect ride or fill-up data.
 */
object ReminderStore {
    private const val PREFS = "ride_reminders"
    private const val KEY_PREFIX = "expiry_"
    private const val KEY_LAST_NOTIFIED = "last_notified_day"

    /** Epoch day of the expiry date; 0 means not set. */
    fun expiryEpochDay(ctx: Context, key: String): Long =
        prefs(ctx).getLong(KEY_PREFIX + key, 0L)

    fun setExpiryEpochDay(ctx: Context, key: String, epochDay: Long) {
        prefs(ctx).edit().putLong(KEY_PREFIX + key, epochDay).apply()
    }

    fun clearExpiry(ctx: Context, key: String) {
        prefs(ctx).edit().remove(KEY_PREFIX + key).apply()
    }

    fun documents(ctx: Context, todayEpoch: Long): List<DocumentReminder> =
        ReminderCalculator.documents.map { (key, label) ->
            ReminderCalculator.document(key, label, expiryEpochDay(ctx, key), todayEpoch)
        }

    fun lastNotifiedDay(ctx: Context): Long = prefs(ctx).getLong(KEY_LAST_NOTIFIED, 0L)

    fun markNotified(ctx: Context, todayEpoch: Long) {
        prefs(ctx).edit().putLong(KEY_LAST_NOTIFIED, todayEpoch).apply()
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
