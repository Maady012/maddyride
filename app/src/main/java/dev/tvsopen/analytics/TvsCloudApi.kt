package dev.tvsopen.analytics

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class TvsAuthSession(
    val userId: Long,
    val fullName: String,
    val mobile: String,
    val email: String,
    val cityName: String,
    val stateName: String,
    val token: String,
)

data class TvsVehicleInfo(
    val vehicleId: Long,
    val vehicleTypeId: Int,
    val frameNo: String,
    val series: String,
    val insertDate: String,
    val totalRides: Int,
    val totalDistanceKm: Double,
    val topSpeedKmh: Double,
    val odometerReading: Double?,
)

data class TvsServiceRecord(
    val jobcardId: Long,
    val serviceType: String,
    val status: String,
    val closedDate: String,
    val odometerKm: String,
    val dealerName: String,
    val serviceMode: String,
)

data class TvsCloudRide(
    val travelId: Long,
    val startMs: Long,
    val endMs: Long,
    val distanceKm: Double,
    val topSpeedKmh: Int,
    val avgSpeedKmh: Double,
    val topRpm: Int,
    val avgMileage: Double,
    val ecoTimeMs: Long,
    val powerTimeMs: Long,
    val startLocation: String,
)

data class TvsVehicleOverview(
    val odometerKm: Double,
    val lastFuelBars: Int,
    val avgMileage: Double,
    val topSpeedKmh: Int,
    val avgSpeedKmh: Double,
    val topRpm: Int,
    val co2SavedKg: String,
    val lastUpdatedDate: String,
    val rides: List<TvsCloudRide>,
)

data class TvsNextServicePlan(
    val nextServiceLabel: String,
    val nextTargetKm: Int,
    val effectiveOdoKm: Float,
    val remainingKm: Int,
    val progress: Float,
    val lastServiceLabel: String?,
    val lastServiceOdoKm: Int?,
    val lastServiceDate: String?,
    val nextDueDate: String? = null,
    val daysRemaining: Long? = null,
)

data class TvsCloudSnapshot(
    val session: TvsAuthSession,
    val vehicle: TvsVehicleInfo?,
    val serviceHistory: List<TvsServiceRecord>,
    val overview: TvsVehicleOverview?,
    val fetchedAtMs: Long,
)

object TvsCloudApi {
    private const val BASE = "https://tvsconnectapi.tvsmotor.com/api/"
    private const val PREFS = "tvs_cloud_prefs"
    private const val KEY_SNAPSHOT = "snapshot_json"

    private val _snapshotFlow = MutableStateFlow<TvsCloudSnapshot?>(null)
    val snapshotFlow: StateFlow<TvsCloudSnapshot?> = _snapshotFlow.asStateFlow()

    fun init(ctx: Context) {
        if (_snapshotFlow.value == null) {
            _snapshotFlow.value = loadCached(ctx)
        }
    }

    fun loadCached(ctx: Context): TvsCloudSnapshot? {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SNAPSHOT, null) ?: return null
        return runCatching { snapshotFromJson(JSONObject(raw)) }.getOrNull()
    }

    fun signOut(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_SNAPSHOT).apply()
        _snapshotFlow.value = null
    }

    suspend fun sendOtp(mobile: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = mobile.trim().takeLast(10)
            require(clean.length == 10 && clean.all { it.isDigit() }) { "Enter a valid 10-digit mobile number" }
            val body = JSONObject().apply {
                put("CountryCode", 91)
                put("Email", "")
                put("FacebookId", "")
                put("GoogleplusId", "")
                put("androidToken", "")
                put("deviceType", "Android")
                put("mobileNumber", clean)
                put("otpLength", 4)
                put("publicKey", "")
            }
            val (code, resp) = httpCall("POST", "${BASE}UserLogin/Loginv1", body.toString(), emptyMap())
            val json = parseJson(code, resp)
            if (code !in 200..299 || !json.optString("Result").equals("success", ignoreCase = true)) {
                error(json.optString("Message").ifBlank { "OTP send failed ($code)" })
            }
            "OTP sent to $clean"
        }
    }

    suspend fun verifyOtpAndFetchAll(ctx: Context, mobile: String, otp: String): Result<TvsCloudSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanMobile = mobile.trim().takeLast(10)
                val cleanOtp = otp.trim()
                require(cleanOtp.length >= 4) { "Enter the OTP received via SMS" }
                val body = JSONObject().apply {
                    put("AndroidToken", "")
                    put("CountryCode", 91)
                    put("EmailId", "")
                    put("MobileNumber", cleanMobile)
                    put("Otp", cleanOtp)
                    put("deviceType", "Android")
                    put("iosToken", "")
                    put("otpLength", cleanOtp.length)
                    put("publicKey", "")
                }
                val (code, resp) = httpCall(
                    "POST",
                    "${BASE}UserLogin/VerifyLoginOtp",
                    body.toString(),
                    mapOf("Version" to "4.0.0"),
                )
                val json = parseJson(code, resp)
                if (code !in 200..299 || !json.optString("Result").equals("success", ignoreCase = true)) {
                    error(json.optString("Message").ifBlank { "OTP verification failed ($code)" })
                }
                val session = parseVerifyOtp(json)
                fetchAndCacheAll(ctx, session)
            }
        }

    suspend fun refreshAll(ctx: Context): Result<TvsCloudSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val current = _snapshotFlow.value ?: loadCached(ctx)
                ?: error("Not signed in to TVS Connect")
            fetchAndCacheAll(ctx, current.session)
        }
    }

    private fun sessionExpired(): Nothing =
        error("TVS session expired — please sign in again with OTP")

    private fun parseJson(code: Int, resp: String): JSONObject =
        runCatching { JSONObject(resp) }.getOrElse {
            error("TVS server returned an unexpected response ($code)")
        }

    private fun fetchAndCacheAll(ctx: Context, session: TvsAuthSession): TvsCloudSnapshot {
        val headers = mapOf(
            "Token" to session.token,
            "UserId" to session.userId.toString(),
            "ICEUserId" to session.userId.toString(),
            "Version" to "4.0.0",
        )
        val (dc, dashRaw) = httpCall(
            "GET",
            "${BASE}UserDashboard/GetDashboardDetail?userid=${session.userId}",
            null,
            headers,
        )
        if (dc == 401) sessionExpired()
        val dashJson = parseJson(dc, dashRaw)
        if (dashJson.optInt("StatusCode") == 401) sessionExpired()
        val vehicle = parseDashboardVehicle(dashJson)

        val history = if (vehicle != null && vehicle.frameNo.isNotBlank()) {
            val frameEnc = URLEncoder.encode(vehicle.frameNo, "UTF-8")
            val (hc, histRaw) = httpCall("GET", "${BASE}Service/GetServiceHistory?frameNo=$frameEnc", null, headers)
            if (hc == 401) sessionExpired()
            if (hc in 200..299) {
                val histJson = parseJson(hc, histRaw)
                if (histJson.optInt("StatusCode") == 401) sessionExpired()
                parseServiceHistory(histJson)
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }

        val overview = if (vehicle != null) {
            val (oc, ovRaw) = httpCall(
                "GET",
                "${BASE}vehicle/overview?UserVehicleId=${vehicle.vehicleId}&UserId=${session.userId}&VehicleTypeId=${vehicle.vehicleTypeId}",
                null,
                headers,
            )
            if (oc == 401) sessionExpired()
            if (oc in 200..299) {
                val ovJson = parseJson(oc, ovRaw)
                if (ovJson.optInt("StatusCode") == 401) sessionExpired()
                parseVehicleOverview(ovJson)
            } else {
                null
            }
        } else {
            null
        }

        val snap = TvsCloudSnapshot(
            session = session,
            vehicle = vehicle,
            serviceHistory = history,
            overview = overview,
            fetchedAtMs = System.currentTimeMillis(),
        )
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SNAPSHOT, snapshotToJson(snap).toString()).apply()
        _snapshotFlow.value = snap
        return snap
    }

    private fun httpCall(
        method: String,
        url: String,
        jsonBody: String?,
        extraHeaders: Map<String, String>,
    ): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", "okhttp/4.9.3")
            extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
            connectTimeout = 15000
            readTimeout = 15000
            if (jsonBody != null) doOutput = true
        }
        if (jsonBody != null) {
            conn.outputStream.use { it.write(jsonBody.toByteArray()) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        return code to text
    }

    private fun freeTierOf(serviceType: String): Int? {
        val t = serviceType.lowercase()
        return when {
            t.contains("1st") -> 1
            t.contains("2nd") -> 2
            t.contains("3rd") -> 3
            else -> null
        }
    }

    /**
     * Next service plan driven by the dealer's own closed service records, so
     * every further service advances: 1st free -> 2nd free -> 3rd free ->
     * periodic paid every 6000 km counted from the last completed service's
     * odometer. A free service that is not in the records yet is never skipped
     * just because the odometer has passed its target.
     *
     * With no closed records at all, the odometer alone picks the milestone
     * (750 / 6000 / 12000 km, then every 6000 km).
     */
    fun computeNextServicePlan(
        effectiveOdoKm: Float,
        history: List<TvsServiceRecord>,
        today: LocalDate = LocalDate.now(),
    ): TvsNextServicePlan {
        val closed = history
            .filter { it.status.equals("Closed", ignoreCase = true) && it.closedDate.isNotBlank() }
            .sortedWith(
                compareBy<TvsServiceRecord> { it.closedDate }
                    .thenBy { it.odometerKm.toIntOrNull() ?: 0 }
            )
        val lastClosed = closed.lastOrNull()
        val lastOdo = lastClosed?.odometerKm?.toIntOrNull()
        val odo = maxOf(effectiveOdoKm, lastOdo?.toFloat() ?: 0f)
        val doneTiers = closed.mapNotNull { freeTierOf(it.serviceType) }.toSet()

        val openTier: Int? = if (closed.isEmpty()) {
            when {
                odo < 750f -> 1
                odo < 6000f -> 2
                odo < 12000f -> 3
                else -> null
            }
        } else {
            (1..3).firstOrNull { it !in doneTiers }
        }

        val triple = if (openTier != null) {
            when (openTier) {
                1 -> Triple(0f, 750, "1st Free Service")
                2 -> Triple(750f, 6000, "2nd Free Service")
                else -> Triple(6000f, 12000, "3rd Free Service")
            }
        } else {
            val base = lastOdo?.takeIf { it > 0 }
                ?: ((odo.toInt() / 6000) * 6000).coerceAtLeast(12000)
            Triple(base.toFloat(), base + 6000, "Periodic Paid Service")
        }
        val prevKm = triple.first
        val targetKm = triple.second
        val label = triple.third

        val intervalDays = if (openTier == 1) 60L else 180L
        val lastDateStr = lastClosed?.closedDate?.take(10)?.takeIf { it.isNotBlank() }
        val lastLocalDate = lastDateStr?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val dueLocalDate = lastLocalDate?.plusDays(intervalDays)
        val daysRem = dueLocalDate?.let { ChronoUnit.DAYS.between(today, it) }

        val remaining = (targetKm - odo.toInt()).coerceAtLeast(0)
        val span = (targetKm - prevKm).coerceAtLeast(1f)
        val kmProgress = ((odo - prevKm) / span).coerceIn(0f, 1f)
        val timeProgress = daysRem?.let { ((intervalDays - it).toFloat() / intervalDays.toFloat()).coerceIn(0f, 1f) } ?: 0f
        val progress = maxOf(kmProgress, timeProgress)

        return TvsNextServicePlan(
            nextServiceLabel = label,
            nextTargetKm = targetKm,
            effectiveOdoKm = odo,
            remainingKm = remaining,
            progress = progress,
            lastServiceLabel = lastClosed?.serviceType?.takeIf { it.isNotBlank() },
            lastServiceOdoKm = lastOdo,
            lastServiceDate = lastDateStr,
            nextDueDate = dueLocalDate?.toString(),
            daysRemaining = daysRem,
        )
    }

    fun parseVerifyOtp(json: JSONObject): TvsAuthSession {
        val arr = json.optJSONArray("Data") ?: error("Missing user data")
        require(arr.length() > 0) { "Empty user data" }
        val u = arr.getJSONObject(0)
        return TvsAuthSession(
            userId = u.getLong("UserId"),
            fullName = u.optString("FullName", "").trim(),
            mobile = u.optString("MobileNumber", ""),
            email = u.optString("Email", ""),
            cityName = u.optString("CityName", ""),
            stateName = u.optString("StateName", ""),
            token = u.optString("Token").ifBlank { u.optString("accessToken", "") },
        )
    }

    fun parseDashboardVehicle(json: JSONObject): TvsVehicleInfo? {
        val data = json.optJSONObject("Data") ?: return null
        val list = data.optJSONArray("AddedVehicleList") ?: return null
        if (list.length() == 0) return null
        val v = list.getJSONObject(0)
        return TvsVehicleInfo(
            vehicleId = v.optLong("VehicleId", 0L),
            vehicleTypeId = v.optInt("vehicalTypeid", 22),
            frameNo = v.optString("FRAME_NO", ""),
            series = v.optString("SERIES", "JUPITER125"),
            insertDate = v.optString("insertDate", ""),
            totalRides = v.optInt("totalRides", 0),
            totalDistanceKm = v.optDouble("totalDistanceTravelled", 0.0),
            topSpeedKmh = v.optDouble("topSpeed", 0.0),
            odometerReading = if (v.isNull("odometerReading")) null else v.optDouble("odometerReading"),
        )
    }

    fun parseServiceHistory(json: JSONObject): List<TvsServiceRecord> {
        val arr = json.optJSONArray("Data") ?: return emptyList()
        val out = mutableListOf<TvsServiceRecord>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                TvsServiceRecord(
                    jobcardId = o.optLong("jobcardId", 0L),
                    serviceType = o.optString("serviceType", ""),
                    status = o.optString("status", ""),
                    closedDate = o.optString("closedDate", ""),
                    odometerKm = o.optString("odoMeterReading", ""),
                    dealerName = o.optString("dealerName", ""),
                    serviceMode = o.optString("serviceMode", ""),
                )
            )
        }
        return out
    }

    fun parseVehicleOverview(json: JSONObject): TvsVehicleOverview? {
        val arr = json.optJSONArray("Data") ?: return null
        if (arr.length() == 0) return null
        val o = arr.getJSONObject(0)
        val ridesArr = o.optJSONArray("LastNRides")
        val rides = mutableListOf<TvsCloudRide>()
        if (ridesArr != null) {
            for (i in 0 until ridesArr.length()) {
                val r = ridesArr.getJSONObject(i)
                rides.add(
                    TvsCloudRide(
                        travelId = r.optLong("travelId", 0L),
                        startMs = r.optDouble("travelStartDateTime", 0.0).toLong(),
                        endMs = r.optDouble("travelEndDateTime", 0.0).toLong(),
                        distanceKm = r.optDouble("totalDistanceOverAll", 0.0),
                        topSpeedKmh = r.optInt("topSpeedOverAll", 0),
                        avgSpeedKmh = r.optDouble("averageSpeedOverAll", 0.0),
                        topRpm = r.optInt("topRPM", 0),
                        avgMileage = r.optDouble("averageMileage", 0.0),
                        ecoTimeMs = r.optLong("ecoModeTotalTime", 0L),
                        powerTimeMs = r.optLong("powerModeTotalTime", 0L),
                        startLocation = r.optString("rideStartLocation", ""),
                    )
                )
            }
        }
        return TvsVehicleOverview(
            odometerKm = o.optDouble("odometerReading", 0.0),
            lastFuelBars = o.optInt("lastFuelStatus", 0),
            avgMileage = o.optDouble("averageMileage", 0.0),
            topSpeedKmh = o.optInt("topSpeedOverAll", o.optInt("topSpeed", 0)),
            avgSpeedKmh = o.optDouble("averageSpeedOverAll", o.optDouble("averageSpeed", 0.0)),
            topRpm = o.optInt("topRPM", 0),
            co2SavedKg = o.optString("co2Saved", "0"),
            lastUpdatedDate = o.optString("lastUpdatedDate", ""),
            rides = rides,
        )
    }

    private fun snapshotToJson(snap: TvsCloudSnapshot): JSONObject = JSONObject().apply {
        put("fetchedAtMs", snap.fetchedAtMs)
        put("session", JSONObject().apply {
            put("userId", snap.session.userId)
            put("fullName", snap.session.fullName)
            put("mobile", snap.session.mobile)
            put("email", snap.session.email)
            put("cityName", snap.session.cityName)
            put("stateName", snap.session.stateName)
            put("token", snap.session.token)
        })
        snap.vehicle?.let { v ->
            put("vehicle", JSONObject().apply {
                put("vehicleId", v.vehicleId)
                put("vehicleTypeId", v.vehicleTypeId)
                put("frameNo", v.frameNo)
                put("series", v.series)
                put("insertDate", v.insertDate)
                put("totalRides", v.totalRides)
                put("totalDistanceKm", v.totalDistanceKm)
                put("topSpeedKmh", v.topSpeedKmh)
                if (v.odometerReading != null) put("odometerReading", v.odometerReading)
            })
        }
        put("serviceHistory", JSONArray().apply {
            snap.serviceHistory.forEach { s ->
                put(JSONObject().apply {
                    put("jobcardId", s.jobcardId)
                    put("serviceType", s.serviceType)
                    put("status", s.status)
                    put("closedDate", s.closedDate)
                    put("odometerKm", s.odometerKm)
                    put("dealerName", s.dealerName)
                    put("serviceMode", s.serviceMode)
                })
            }
        })
        snap.overview?.let { ov ->
            put("overview", JSONObject().apply {
                put("odometerKm", ov.odometerKm)
                put("lastFuelBars", ov.lastFuelBars)
                put("avgMileage", ov.avgMileage)
                put("topSpeedKmh", ov.topSpeedKmh)
                put("avgSpeedKmh", ov.avgSpeedKmh)
                put("topRpm", ov.topRpm)
                put("co2SavedKg", ov.co2SavedKg)
                put("lastUpdatedDate", ov.lastUpdatedDate)
                put("rides", JSONArray().apply {
                    ov.rides.forEach { r ->
                        put(JSONObject().apply {
                            put("travelId", r.travelId)
                            put("startMs", r.startMs)
                            put("endMs", r.endMs)
                            put("distanceKm", r.distanceKm)
                            put("topSpeedKmh", r.topSpeedKmh)
                            put("avgSpeedKmh", r.avgSpeedKmh)
                            put("topRpm", r.topRpm)
                            put("avgMileage", r.avgMileage)
                            put("ecoTimeMs", r.ecoTimeMs)
                            put("powerTimeMs", r.powerTimeMs)
                            put("startLocation", r.startLocation)
                        })
                    }
                })
            })
        }
    }

    private fun snapshotFromJson(j: JSONObject): TvsCloudSnapshot {
        val sj = j.getJSONObject("session")
        val session = TvsAuthSession(
            userId = sj.getLong("userId"),
            fullName = sj.optString("fullName", ""),
            mobile = sj.optString("mobile", ""),
            email = sj.optString("email", ""),
            cityName = sj.optString("cityName", ""),
            stateName = sj.optString("stateName", ""),
            token = sj.getString("token"),
        )
        val vehicle = j.optJSONObject("vehicle")?.let { vj ->
            TvsVehicleInfo(
                vehicleId = vj.getLong("vehicleId"),
                vehicleTypeId = vj.getInt("vehicleTypeId"),
                frameNo = vj.getString("frameNo"),
                series = vj.getString("series"),
                insertDate = vj.optString("insertDate", ""),
                totalRides = vj.optInt("totalRides", 0),
                totalDistanceKm = vj.optDouble("totalDistanceKm", 0.0),
                topSpeedKmh = vj.optDouble("topSpeedKmh", 0.0),
                odometerReading = if (vj.has("odometerReading")) vj.getDouble("odometerReading") else null,
            )
        }
        val history = mutableListOf<TvsServiceRecord>()
        j.optJSONArray("serviceHistory")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                history.add(
                    TvsServiceRecord(
                        jobcardId = o.getLong("jobcardId"),
                        serviceType = o.getString("serviceType"),
                        status = o.getString("status"),
                        closedDate = o.getString("closedDate"),
                        odometerKm = o.getString("odometerKm"),
                        dealerName = o.getString("dealerName"),
                        serviceMode = o.optString("serviceMode", ""),
                    )
                )
            }
        }
        val overview = j.optJSONObject("overview")?.let { oj ->
            val rides = mutableListOf<TvsCloudRide>()
            oj.optJSONArray("rides")?.let { rarr ->
                for (i in 0 until rarr.length()) {
                    val r = rarr.getJSONObject(i)
                    rides.add(
                        TvsCloudRide(
                            travelId = r.getLong("travelId"),
                            startMs = r.getLong("startMs"),
                            endMs = r.getLong("endMs"),
                            distanceKm = r.getDouble("distanceKm"),
                            topSpeedKmh = r.getInt("topSpeedKmh"),
                            avgSpeedKmh = r.getDouble("avgSpeedKmh"),
                            topRpm = r.getInt("topRpm"),
                            avgMileage = r.getDouble("avgMileage"),
                            ecoTimeMs = r.getLong("ecoTimeMs"),
                            powerTimeMs = r.getLong("powerTimeMs"),
                            startLocation = r.optString("startLocation", ""),
                        )
                    )
                }
            }
            TvsVehicleOverview(
                odometerKm = oj.getDouble("odometerKm"),
                lastFuelBars = oj.getInt("lastFuelBars"),
                avgMileage = oj.getDouble("avgMileage"),
                topSpeedKmh = oj.getInt("topSpeedKmh"),
                avgSpeedKmh = oj.getDouble("avgSpeedKmh"),
                topRpm = oj.getInt("topRpm"),
                co2SavedKg = oj.optString("co2SavedKg", "0"),
                lastUpdatedDate = oj.optString("lastUpdatedDate", ""),
                rides = rides,
            )
        }
        return TvsCloudSnapshot(
            session = session,
            vehicle = vehicle,
            serviceHistory = history,
            overview = overview,
            fetchedAtMs = j.optLong("fetchedAtMs", 0L),
        )
    }
}
