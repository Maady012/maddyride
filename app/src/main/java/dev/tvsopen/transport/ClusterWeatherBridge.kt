package dev.tvsopen.transport

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.LocationManager
import dev.tvsopen.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Fetches live local weather + city name and builds 20-byte Jupiter 125
 * cluster frames for DATA_ID_CURRENT_LOCATION (0x5C / 92) and
 * DATA_ID_WEATHER (0x5D / 93).
 */
object ClusterWeatherBridge {
    private const val TAG = "ClusterWeather"
    private const val DATA_ID_LOCATION = 0x5C // 92
    private const val DATA_ID_WEATHER = 0x5D  // 93

    fun buildLocationFrame(city: String): ByteArray {
        val frame = ByteArray(20)
        frame[0] = 0x5A
        frame[1] = DATA_ID_LOCATION.toByte()
        val bytes = city.trim().take(16).toByteArray(Charsets.US_ASCII)
        bytes.copyInto(frame, destinationOffset = 2)
        frame[19] = 0xFF.toByte()
        return frame
    }

    fun buildWeatherFrame(tempC: Int, weatherCode: Int): ByteArray {
        val frame = ByteArray(20)
        frame[0] = 0x5A
        frame[1] = DATA_ID_WEATHER.toByte()
        val label = "${tempC}C ${weatherLabel(weatherCode)}".take(16).toByteArray(Charsets.US_ASCII)
        label.copyInto(frame, destinationOffset = 2)
        frame[19] = 0xFF.toByte()
        return frame
    }

    private fun weatherLabel(code: Int): String = when (code) {
        0 -> "Clear"
        in 1..3 -> "Cloudy"
        in 45..48 -> "Fog"
        in 51..67 -> "Rain"
        in 71..77 -> "Snow"
        in 80..82 -> "Showers"
        in 95..99 -> "Storm"
        else -> "Fair"
    }

    @SuppressLint("MissingPermission")
    suspend fun sendWeatherToCluster(ctx: Context, transport: ClusterTransport) {
        withContext(Dispatchers.IO) {
            runCatching {
                val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                val loc = try {
                    lm?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                        ?: lm?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                } catch (_: SecurityException) {
                    null
                }
                val lat = loc?.latitude ?: 12.9716
                val lon = loc?.longitude ?: 77.5946

                val city = runCatching {
                    @Suppress("DEPRECATION")
                    Geocoder(ctx, Locale.getDefault()).getFromLocation(lat, lon, 1)
                        ?.firstOrNull()?.locality
                }.getOrNull().orEmpty().ifBlank { "Bengaluru" }

                val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true"
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                val resp = conn.inputStream.bufferedReader().use { it.readText() }
                val cw = JSONObject(resp).getJSONObject("current_weather")
                val tempC = cw.getDouble("temperature").roundToInt()
                val wCode = cw.getInt("weathercode")

                transport.write(buildLocationFrame(city))
                transport.write(buildWeatherFrame(tempC, wCode))
                Log.i(TAG, "sent weather to cluster: $city, ${tempC}C (code $wCode)")
            }.onFailure {
                Log.w(TAG, "weather push skipped: ${it.message}")
            }
        }
    }
}
