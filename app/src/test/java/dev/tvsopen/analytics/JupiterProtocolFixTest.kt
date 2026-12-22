package dev.tvsopen.analytics

import dev.tvsopen.protocol.DecodedFrame
import dev.tvsopen.protocol.Field
import dev.tvsopen.session.Telemetry
import dev.tvsopen.session.reduce
import dev.tvsopen.transport.ClusterWeatherBridge
import org.junit.Assert.assertEquals
import org.junit.Test

class JupiterProtocolFixTest {

    @Test
    fun jupiter125MapsFuelEconomyStatusAndSideStand() {
        val primary = DecodedFrame(
            startId = 0x5A,
            dataId = 0x10,
            fields = mapOf(
                2 to Field.SPEED,
                3 to Field.ODOMETER,
                6 to Field.FUEL_LEVEL,
                8 to Field.ECONOMY_STATUS,
            ),
            values = mapOf(
                2 to 42L,
                3 to 12345L,
                6 to 0x26L,
                8 to 1L,
            ),
            raw = ByteArray(20),
        )
        val afterPrimary = Telemetry().reduce(
            frame = primary,
            fuelLowNibble = true,
            nowMillis = 1000L,
            fuelBarMax = Telemetry.FUEL_BAR_MAX,
        )
        assertEquals(6, afterPrimary.fuelBars)
        assertEquals(1, afterPrimary.tripStatus)
        assertEquals(1234.5, afterPrimary.odometerKm!!, 0.01)

        val service = DecodedFrame(
            startId = 0x5A,
            dataId = 0x11,
            fields = mapOf(
                4 to Field.SERVICE_REMINDER,
                5 to Field.SIDE_STAND_SWITCH,
            ),
            values = mapOf(
                4 to 1L,
                5 to 1L,
            ),
            raw = ByteArray(20),
        )
        val afterService = afterPrimary.reduce(
            frame = service,
            fuelLowNibble = true,
            nowMillis = 2000L,
            fuelBarMax = Telemetry.FUEL_BAR_MAX,
        )
        assertEquals(true, afterService.serviceDue)
        assertEquals(true, afterService.sideStandDown)
    }

    @Test
    fun weatherAndLocationFramesHaveValid20ByteFraming() {
        val loc = ClusterWeatherBridge.buildLocationFrame("Bengaluru")
        assertEquals(20, loc.size)
        assertEquals(0x5A, loc[0].toInt() and 0xFF)
        assertEquals(0x5C, loc[1].toInt() and 0xFF)
        assertEquals(0xFF, loc[19].toInt() and 0xFF)

        val weather = ClusterWeatherBridge.buildWeatherFrame(26, 0)
        assertEquals(20, weather.size)
        assertEquals(0x5A, weather[0].toInt() and 0xFF)
        assertEquals(0x5D, weather[1].toInt() and 0xFF)
        assertEquals(0xFF, weather[19].toInt() and 0xFF)
    }

}
