package dev.tvsopen.analytics

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guards the one upgrade path that can silently destroy rider history: an app
 * update opening a database created by an older version. The old implementation
 * dropped every table in onUpgrade, so these tests would have failed loudly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatabaseMigrationTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "jupiter_analytics.db"

    /** Old (v1) schema: fewer columns and no ride_waypoints table at all. */
    private class LegacyDb(ctx: Context, name: String) : SQLiteOpenHelper(ctx, name, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE refills (id INTEGER PRIMARY KEY AUTOINCREMENT, timestamp INTEGER, " +
                    "odometerKm REAL, liters REAL, costInr REAL, pricePerLiter REAL, preFillBars INTEGER, " +
                    "postFillBars INTEGER, preFillPct REAL, postFillPct REAL, isFullTank INTEGER)"
            )
            db.execSQL(
                "CREATE TABLE ride_sessions (id INTEGER PRIMARY KEY AUTOINCREMENT, dateEpochDay INTEGER, " +
                    "startTimeMs INTEGER, endTimeMs INTEGER, durationSec INTEGER, movingSec INTEGER, " +
                    "idleSec INTEGER, distanceKm REAL, startOdometerKm REAL, endOdometerKm REAL, " +
                    "topSpeedKmh INTEGER, avgSpeedKmh REAL, ecoPct REAL, cruisePct REAL, powerPct REAL, " +
                    "harshBrakeCount INTEGER, smoothAccelPct REAL, ecoScore INTEGER)"
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    @After
    fun cleanUp() {
        ctx.deleteDatabase(dbName)
    }

    @Test
    fun upgradeKeepsEveryRideAndFillUpAndAddsNewColumns() = runBlocking {
        ctx.deleteDatabase(dbName)

        val legacy = LegacyDb(ctx, dbName)
        val old = legacy.writableDatabase
        old.execSQL(
            "INSERT INTO refills (timestamp, odometerKm, liters, costInr, pricePerLiter, preFillBars, " +
                "postFillBars, preFillPct, postFillPct, isFullTank) " +
                "VALUES (1000, 1000.0, 3.0, 300.0, 100.0, 2, 6, 33.3, 100.0, 1)"
        )
        old.execSQL(
            "INSERT INTO ride_sessions (dateEpochDay, startTimeMs, endTimeMs, durationSec, movingSec, " +
                "idleSec, distanceKm, startOdometerKm, endOdometerKm, topSpeedKmh, avgSpeedKmh, ecoPct, " +
                "cruisePct, powerPct, harshBrakeCount, smoothAccelPct, ecoScore) " +
                "VALUES (20000, 1000, 2000, 600, 500, 100, 3.5, 1000.0, 1003.5, 45, 22.0, 80.0, " +
                "10.0, 10.0, 1, 90.0, 88)"
        )
        legacy.close()

        val upgraded = AnalyticsDatabase(ctx)
        val dao = upgraded.dao()

        val refills = dao.getAllRefillsOnce()
        val rides = dao.getAllRidesOnce()
        assertEquals(1, refills.size)
        assertEquals(3.0f, refills[0].liters, 0.01f)
        assertEquals(300f, refills[0].costInr, 0.01f)
        assertEquals(1, rides.size)
        assertEquals(3.5f, rides[0].distanceKm, 0.01f)
        assertEquals(88, rides[0].ecoScore)

        // The migration added the newer columns and the missing waypoints table.
        val db = upgraded.writableDatabase
        assertEquals(2, db.version)
        db.execSQL("UPDATE refills SET isConfirmed = 1, notes = 'kept'")
        db.execSQL("UPDATE ride_sessions SET isgActiveSec = 0, sideStandTriggered = 0")
        db.execSQL(
            "INSERT INTO ride_waypoints (rideId, timestampMs, latitude, longitude) " +
                "VALUES (${rides[0].id}, 1500, 12.9, 77.5)"
        )
        assertEquals(1, dao.getWaypointsForRideOnce(rides[0].id).size)

        // Re-opening an already-current database must not run anything destructive.
        upgraded.close()
        val reopened = AnalyticsDatabase(ctx)
        assertEquals(1, reopened.dao().getAllRefillsOnce().size)
        assertEquals(1, reopened.dao().getAllRidesOnce().size)
        assertTrue(reopened.dao().getAllRidesOnce().first().distanceKm > 3f)
        reopened.close()
    }
}
