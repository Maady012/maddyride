package dev.tvsopen.analytics

import android.content.Context
import dev.tvsopen.prefs.RidePrefs
import dev.tvsopen.session.Session
import dev.tvsopen.ui.theme.ThemePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CloudAuthState(
    val supabaseUrl: String = "",
    val anonKey: String = "",
    val email: String = "",
    val userId: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtSec: Long = 0L,
    val lastSyncedAtMs: Long = 0L,
    val autoSyncEnabled: Boolean = true,
    val status: String = "Not signed in",
) {
    val isSignedIn: Boolean get() = accessToken.isNotBlank() && userId.isNotBlank()
    val hasConfig: Boolean get() = supabaseUrl.isNotBlank() && anonKey.isNotBlank()
}

object SupabaseCloudSync {
    private const val PREFS = "supabase_cloud_prefs"
    private const val APP_PREFS = "tvsride"
    private const val DEFAULT_SUPABASE_URL = "https://acyhldqzlwffcuojqcmm.supabase.co"
    private const val DEFAULT_ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImFjeWhsZHF6bHdmZmN1b2pxY21tIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTczMjg4MDEsImV4cCI6MjExMjkwNDgwMX0.fezKcrWpKtWPZBmzEXmY8rDtFe32uw_VztBknWIIxKc"

    @Volatile
    internal var isApplyingRemotePrefs: Boolean = false

    fun getState(ctx: Context): CloudAuthState {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return CloudAuthState(
            supabaseUrl = (sp.getString("url", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_SUPABASE_URL),
            anonKey = (sp.getString("anon", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_ANON_KEY),
            email = sp.getString("email", "") ?: "",
            userId = sp.getString("uid", "") ?: "",
            accessToken = sp.getString("token", "") ?: "",
            refreshToken = sp.getString("refresh_token", "") ?: "",
            expiresAtSec = sp.getLong("expires_at_sec", 0L),
            lastSyncedAtMs = sp.getLong("last_synced_ms", 0L),
            autoSyncEnabled = sp.getBoolean("auto_sync", true),
            status = sp.getString("status", "Not signed in") ?: "Not signed in",
        )
    }

    fun saveConfig(ctx: Context, url: String, anonKey: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("url", url.trim().trimEnd('/'))
            .putString("anon", anonKey.trim())
            .apply()
        CloudSyncManager.refreshState(ctx)
    }

    fun setAutoSyncEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("auto_sync", enabled)
            .apply()
        CloudSyncManager.refreshState(ctx)
    }

    internal fun markPrefsModified(ctx: Context, nowMs: Long = System.currentTimeMillis()) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("prefs_updated_ms", nowMs)
            .apply()
    }

    internal fun getPrefsUpdatedAtMs(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("prefs_updated_ms", 0L)

    fun signOut(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("uid")
            .remove("token")
            .remove("refresh_token")
            .remove("expires_at_sec")
            .putString("status", "Signed out")
            .apply()
        AnalyticsBackupManager.setSyncStatus(ctx, "Signed out")
        CloudSyncManager.refreshState(ctx)
    }

    suspend fun signIn(ctx: Context, email: String, password: String, isSignUp: Boolean): CloudAuthState =
        withContext(Dispatchers.IO) {
            val st = getState(ctx)
            if (!st.hasConfig) {
                val msg = "Set Supabase URL & Anon Key first"
                setStatus(ctx, msg)
                return@withContext getState(ctx)
            }
            val endpoint = if (isSignUp) "/auth/v1/signup" else "/auth/v1/token?grant_type=password"
            try {
                val conn = (URL("${st.supabaseUrl}$endpoint").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("apikey", st.anonKey)
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                    connectTimeout = 10000
                    readTimeout = 10000
                }
                val body = JSONObject().apply {
                    put("email", email.trim())
                    put("password", password)
                }
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() } ?: ""
                if (code !in 200..299) {
                    val errMsg = runCatching {
                        val j = JSONObject(resp)
                        j.optString("error_description").ifBlank { j.optString("msg", "Auth failed ($code)") }
                    }.getOrDefault("Auth failed ($code)")
                    setStatus(ctx, errMsg)
                    return@withContext getState(ctx)
                }
                val json = JSONObject(resp)
                val token = json.optString("access_token", "")
                val refresh = json.optString("refresh_token", "")
                val expiresIn = json.optLong("expires_in", 3600L)
                val expiresAt = (System.currentTimeMillis() / 1000L) + expiresIn
                val uid = json.optJSONObject("user")?.optString("id", "") ?: ""
                val statusMsg = if (token.isNotBlank()) "Signed in as ${email.trim()}" else "Check email to confirm"
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString("email", email.trim())
                    .putString("uid", uid)
                    .putString("token", token)
                    .putString("refresh_token", refresh)
                    .putLong("expires_at_sec", expiresAt)
                    .putString("status", statusMsg)
                    .apply()
                CloudSyncManager.refreshState(ctx)
                if (token.isNotBlank() && uid.isNotBlank()) {
                    syncAll(ctx, AnalyticsDatabase.get(ctx).dao())
                }
                getState(ctx)
            } catch (e: Exception) {
                setStatus(ctx, "Auth error: ${e.message}")
                getState(ctx)
            }
        }

    private fun refreshSessionIfNeeded(ctx: Context, force: Boolean = false): CloudAuthState {
        val st = getState(ctx)
        if (!st.hasConfig || st.refreshToken.isBlank()) return st
        val nowSec = System.currentTimeMillis() / 1000L
        if (!force && st.accessToken.isNotBlank() && st.expiresAtSec > nowSec + 60L) {
            return st
        }
        return try {
            val conn = (URL("${st.supabaseUrl}/auth/v1/token?grant_type=refresh_token").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("apikey", st.anonKey)
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 10000
                readTimeout = 10000
            }
            val body = JSONObject().put("refresh_token", st.refreshToken)
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            if (code in 200..299) {
                val resp = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(resp)
                val token = json.optString("access_token", "")
                val refresh = json.optString("refresh_token", st.refreshToken)
                val expiresIn = json.optLong("expires_in", 3600L)
                val expiresAt = (System.currentTimeMillis() / 1000L) + expiresIn
                if (token.isNotBlank()) {
                    ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString("token", token)
                        .putString("refresh_token", refresh)
                        .putLong("expires_at_sec", expiresAt)
                        .apply()
                }
            }
            getState(ctx)
        } catch (_: Exception) {
            st
        }
    }

    suspend fun syncAll(ctx: Context, dao: AnalyticsDao): String = withContext(Dispatchers.IO) {
        var st = refreshSessionIfNeeded(ctx)
        if (!st.isSignedIn) {
            val msg = "Sign in to sync"
            setStatus(ctx, msg)
            return@withContext msg
        }
        try {
            val local = captureLocalSnapshot(ctx, dao)
            val remoteResult = fetchRemoteSnapshot(st)
            if (remoteResult.httpCode == 401) {
                st = refreshSessionIfNeeded(ctx, force = true)
            }
            val remote = if (remoteResult.httpCode == 401) {
                fetchRemoteSnapshot(st).snapshot
            } else {
                remoteResult.snapshot
            }

            val filteredRemote = remote?.let { snapshot ->
                // Deleted or re-keyed fills must not come back from the cloud.
                snapshot.copy(refills = snapshot.refills.filterNot { dao.isRefillTombstoned(it) })
            }
            val merged = if (filteredRemote != null) {
                CloudSnapshotCodec.merge(local, filteredRemote)
            } else {
                local
            }

            dao.applyMergedData(merged.refills, merged.rides, merged.waypoints)
            if (merged.prefsUpdatedAtMs > local.prefsUpdatedAtMs && merged.prefs.isNotEmpty()) {
                applyRemotePrefs(ctx, merged.prefs, merged.prefsUpdatedAtMs)
            }

            val payloadJson = CloudSnapshotCodec.toJson(merged).toString()
            val row = JSONObject().apply {
                put("user_id", st.userId)
                put("payload", payloadJson)
                put("updated_at", merged.updatedAtMs)
            }
            val pushCode = pushRow(st, row)
            val nowMs = System.currentTimeMillis()
            val msg = if (pushCode in 200..299) {
                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs))
                "Synced • $timeStr"
            } else {
                "Sync failed ($pushCode)"
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .apply {
                    if (pushCode in 200..299) putLong("last_synced_ms", nowMs)
                    putString("status", msg)
                }
                .apply()
            AnalyticsBackupManager.setSyncStatus(ctx, msg)
            CloudSyncManager.refreshState(ctx)
            msg
        } catch (e: Exception) {
            val msg = "Sync offline: ${e.message ?: "network error"}"
            setStatus(ctx, msg)
            AnalyticsBackupManager.setSyncStatus(ctx, msg)
            msg
        }
    }

    private data class RemoteFetchResult(val httpCode: Int, val snapshot: FullAppSnapshot?)

    private fun fetchRemoteSnapshot(st: CloudAuthState): RemoteFetchResult {
        val uidEncoded = URLEncoder.encode(st.userId, "UTF-8")
        val url = "${st.supabaseUrl}/rest/v1/jupiter_backups?user_id=eq.$uidEncoded&select=payload,updated_at&limit=1"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("apikey", st.anonKey)
            setRequestProperty("Authorization", "Bearer ${st.accessToken}")
            connectTimeout = 10000
            readTimeout = 10000
        }
        val code = conn.responseCode
        if (code !in 200..299) return RemoteFetchResult(code, null)
        val resp = conn.inputStream.bufferedReader().use { it.readText() }
        val arr = JSONArray(resp)
        if (arr.length() == 0) return RemoteFetchResult(code, null)
        val row = arr.getJSONObject(0)
        val rawPayload = row.opt("payload")
        val payloadObj = when (rawPayload) {
            is JSONObject -> rawPayload
            is String -> if (rawPayload.isNotBlank()) JSONObject(rawPayload) else null
            else -> null
        } ?: return RemoteFetchResult(code, null)
        return RemoteFetchResult(code, CloudSnapshotCodec.fromJson(payloadObj))
    }

    private fun pushRow(st: CloudAuthState, row: JSONObject): Int {
        val conn = (URL("${st.supabaseUrl}/rest/v1/jupiter_backups").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("apikey", st.anonKey)
            setRequestProperty("Authorization", "Bearer ${st.accessToken}")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Prefer", "resolution=merge-duplicates")
            doOutput = true
            connectTimeout = 10000
            readTimeout = 10000
        }
        conn.outputStream.use { it.write(row.toString().toByteArray()) }
        return conn.responseCode
    }

    private suspend fun captureLocalSnapshot(ctx: Context, dao: AnalyticsDao): FullAppSnapshot {
        val refills = dao.getAllRefillsOnce()
        val rides = dao.getAllRidesOnce()
        val waypoints = dao.getAllWaypointsWithRideStartOnce()
        val sp = ctx.applicationContext.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)
        val prefsMap = linkedMapOf<String, PrefEntry>()
        sp.all.forEach { (k, v) ->
            when (v) {
                is Boolean -> prefsMap[k] = PrefEntry("B", v)
                is Int -> prefsMap[k] = PrefEntry("I", v)
                is Long -> prefsMap[k] = PrefEntry("L", v)
                is Float -> prefsMap[k] = PrefEntry("F", v)
                is String -> prefsMap[k] = PrefEntry("S", v)
                is Set<*> -> prefsMap[k] = PrefEntry("SS", v.map { it.toString() }.toSet())
            }
        }
        val prefsAt = getPrefsUpdatedAtMs(ctx)
        return FullAppSnapshot(
            version = 3,
            updatedAtMs = System.currentTimeMillis(),
            prefsUpdatedAtMs = prefsAt,
            refills = refills,
            rides = rides,
            waypoints = waypoints,
            prefs = prefsMap,
        )
    }

    private fun applyRemotePrefs(ctx: Context, prefs: Map<String, PrefEntry>, prefsUpdatedAtMs: Long) {
        isApplyingRemotePrefs = true
        try {
            val sp = ctx.applicationContext.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)
            val editor = sp.edit()
            prefs.forEach { (k, entry) ->
                when (entry.type) {
                    "B" -> (entry.value as? Boolean)?.let { editor.putBoolean(k, it) }
                    "I" -> (entry.value as? Number)?.let { editor.putInt(k, it.toInt()) }
                    "L" -> (entry.value as? Number)?.let { editor.putLong(k, it.toLong()) }
                    "F" -> (entry.value as? Number)?.let { editor.putFloat(k, it.toFloat()) }
                    "S" -> (entry.value as? String)?.let { editor.putString(k, it) }
                    "SS" -> (entry.value as? Set<*>)?.let { s ->
                        editor.putStringSet(k, s.map { it.toString() }.toSet())
                    }
                }
            }
            editor.apply()
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong("prefs_updated_ms", prefsUpdatedAtMs)
                .apply()
            RidePrefs.load(ctx).reloadFromDisk()
            ThemePrefs.reload(ctx)
            Session.loadParked(ctx)
        } finally {
            isApplyingRemotePrefs = false
        }
    }

    private fun setStatus(ctx: Context, msg: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("status", msg)
            .apply()
        CloudSyncManager.refreshState(ctx)
    }
}
