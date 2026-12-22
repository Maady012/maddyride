package dev.tvsopen.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSnapshotCodecTest {

    @Test
    fun roundTripJsonPreservesAllScreenData() {
        val refill = RefillEntity(
            timestamp = 1_700_000_000_000L,
            odometerKm = 1234.5f,
            liters = 3.2f,
            costInr = 340f,
            pricePerLiter = 106.25f,
            preFillBars = 2,
            postFillBars = 7,
            preFillPct = 25f,
            postFillPct = 87.5f,
            isFullTank = false,
            isAutoDetected = true,
            isConfirmed = true,
            notes = "HP pump, near college",
        )
        val ride = RideSessionEntity(
            dateEpochDay = 20000L,
            startTimeMs = 1_700_000_100_000L,
            endTimeMs = 1_700_000_700_000L,
            durationSec = 600,
            movingSec = 520,
            idleSec = 80,
            isgActiveSec = 30,
            distanceKm = 8.4f,
            startOdometerKm = 1234.5f,
            endOdometerKm = 1242.9f,
            topSpeedKmh = 58,
            avgSpeedKmh = 41.2f,
            ecoPct = 70f,
            cruisePct = 25f,
            powerPct = 5f,
            harshBrakeCount = 1,
            smoothAccelPct = 92f,
            ecoScore = 88,
            estimatedFuelLiters = 0.16f,
            estimatedCostInr = 17f,
            startBatteryV = 12.4f,
            endBatteryV = 12.1f,
            startFuelBars = 4,
            endFuelBars = 3,
            clusterAvgKmpl = 54,
            clusterDteKm = 180,
            milOn = true,
            sideStandTriggered = true,
        )
        val wp = SnapshotWaypoint(
            rideStartTimeMs = 1_700_000_100_000L,
            timestampMs = 1_700_000_110_000L,
            latitude = 10.015,
            longitude = 76.341,
            speedKmh = 42.5f,
            isHarshBrake = false,
            isIsgStopped = true,
        )
        val prefs = mapOf(
            "theme_mode" to PrefEntry("S", "DARK"),
            "rider_name" to PrefEntry("S", "Athul"),
            "auto_connect" to PrefEntry("B", true),
            "parked_at" to PrefEntry("L", 1_700_000_800_000L),
            "home_cards" to PrefEntry("SS", setOf("speed", "fuel", "odo")),
        )

        val original = FullAppSnapshot(
            version = 3,
            updatedAtMs = 1_700_000_900_000L,
            prefsUpdatedAtMs = 1_700_000_850_000L,
            refills = listOf(refill),
            rides = listOf(ride),
            waypoints = listOf(wp),
            prefs = prefs,
        )

        val decoded = CloudSnapshotCodec.fromJson(CloudSnapshotCodec.toJson(original))
        assertEquals(1, decoded.refills.size)
        assertEquals(refill.odometerKm, decoded.refills[0].odometerKm, 0.01f)
        assertEquals("HP pump, near college", decoded.refills[0].notes)
        assertEquals(1, decoded.rides.size)
        assertEquals(ride.startTimeMs, decoded.rides[0].startTimeMs)
        assertEquals(12.4f, decoded.rides[0].startBatteryV!!, 0.01f)
        assertEquals(12.1f, decoded.rides[0].endBatteryV!!, 0.01f)
        assertEquals(4, decoded.rides[0].startFuelBars)
        assertEquals(3, decoded.rides[0].endFuelBars)
        assertEquals(54, decoded.rides[0].clusterAvgKmpl)
        assertEquals(180, decoded.rides[0].clusterDteKm)
        assertTrue(decoded.rides[0].milOn)
        assertTrue(decoded.rides[0].sideStandTriggered)
        assertEquals(1, decoded.waypoints.size)
        assertEquals(wp.latitude, decoded.waypoints[0].latitude, 0.0001)
        assertEquals("DARK", decoded.prefs["theme_mode"]?.value)
        assertEquals(true, decoded.prefs["auto_connect"]?.value)
        assertEquals(1_700_000_800_000L, decoded.prefs["parked_at"]?.value)
        assertEquals(setOf("speed", "fuel", "odo"), decoded.prefs["home_cards"]?.value)
        assertEquals(original.prefsUpdatedAtMs, decoded.prefsUpdatedAtMs)
    }

    @Test
    fun mergeUnionsRidesAndRefillsWithoutDuplicates() {
        val localRefill = RefillEntity(
            timestamp = 1000L, odometerKm = 500f, liters = 2f, costInr = 200f,
            pricePerLiter = 100f, preFillBars = 1, postFillBars = 5,
            preFillPct = 12.5f, postFillPct = 62.5f,
            isFullTank = false, isAutoDetected = true, isConfirmed = true,
        )
        val remoteSameRefillUnconfirmed = localRefill.copy(isConfirmed = false)
        val remoteExtraRefill = localRefill.copy(timestamp = 2000L, odometerKm = 650f)

        val localRide = RideSessionEntity(
            dateEpochDay = 10L, startTimeMs = 5000L, endTimeMs = 5600L, durationSec = 600,
            movingSec = 500, idleSec = 100, isgActiveSec = 0, distanceKm = 5f,
            startOdometerKm = 500f, endOdometerKm = 505f, topSpeedKmh = 50, avgSpeedKmh = 30f,
            ecoPct = 80f, cruisePct = 20f, powerPct = 0f, harshBrakeCount = 0,
            smoothAccelPct = 95f, ecoScore = 90, estimatedFuelLiters = 0.1f, estimatedCostInr = 10f,
        )
        val remoteRideOnly = localRide.copy(startTimeMs = 9000L, endTimeMs = 9300L, durationSec = 300)

        val merged = CloudSnapshotCodec.merge(
            local = FullAppSnapshot(refills = listOf(localRefill), rides = listOf(localRide)),
            remote = FullAppSnapshot(
                refills = listOf(remoteSameRefillUnconfirmed, remoteExtraRefill),
                rides = listOf(remoteRideOnly),
            ),
            nowMs = 12345L,
        )

        assertEquals(2, merged.refills.size)
        assertTrue(merged.refills.first { it.timestamp == 1000L }.isConfirmed)
        assertEquals(2, merged.rides.size)
        assertEquals(listOf(9000L, 5000L), merged.rides.map { it.startTimeMs })
    }

    @Test
    fun mergePrefsUsesLastWriteWins() {
        val local = FullAppSnapshot(
            prefsUpdatedAtMs = 100L,
            prefs = mapOf("theme_mode" to PrefEntry("S", "LIGHT")),
        )
        val remote = FullAppSnapshot(
            prefsUpdatedAtMs = 200L,
            prefs = mapOf("theme_mode" to PrefEntry("S", "DARK")),
        )
        val merged = CloudSnapshotCodec.merge(local, remote, nowMs = 300L)
        assertEquals("DARK", merged.prefs["theme_mode"]?.value)
        assertEquals(200L, merged.prefsUpdatedAtMs)
    }
}
