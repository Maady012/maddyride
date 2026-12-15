package dev.tvsopen.analytics

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object CloudSyncManager {
    private const val APP_PREFS = "tvsride"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    @Volatile
    private var initialized = false

    @Volatile
    private var debounceJob: Job? = null

    // Strong reference required: SharedPreferences holds listeners in a WeakHashMap.
    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val _stateFlow = MutableStateFlow(CloudAuthState())
    val stateFlow: StateFlow<CloudAuthState> = _stateFlow.asStateFlow()

    private val _isSyncingFlow = MutableStateFlow(false)
    val isSyncingFlow: StateFlow<Boolean> = _isSyncingFlow.asStateFlow()

    fun init(ctx: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = ctx.applicationContext
            _stateFlow.value = SupabaseCloudSync.getState(appCtx)
            val sp = appCtx.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                if (!SupabaseCloudSync.isApplyingRemotePrefs) {
                    SupabaseCloudSync.markPrefsModified(appCtx)
                    scheduleDebouncedSync(appCtx)
                }
            }
            prefListener = listener
            sp.registerOnSharedPreferenceChangeListener(listener)

            AnalyticsDatabase.get(appCtx).dao().addMutationListener {
                scheduleDebouncedSync(appCtx)
            }
            initialized = true
        }
    }

    fun refreshState(ctx: Context) {
        _stateFlow.value = SupabaseCloudSync.getState(ctx.applicationContext)
    }

    fun onAppForeground(ctx: Context) {
        val appCtx = ctx.applicationContext
        val st = SupabaseCloudSync.getState(appCtx)
        if (st.isSignedIn && st.autoSyncEnabled) {
            scope.launch { syncNow(appCtx) }
        }
    }

    fun scheduleDebouncedSync(ctx: Context, delayMs: Long = 3500L) {
        val appCtx = ctx.applicationContext
        val st = SupabaseCloudSync.getState(appCtx)
        if (!st.isSignedIn || !st.autoSyncEnabled) return
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(delayMs)
            syncNow(appCtx)
        }
    }

    suspend fun syncNow(ctx: Context, force: Boolean = false): String {
        val appCtx = ctx.applicationContext
        val st = SupabaseCloudSync.getState(appCtx)
        if (!st.isSignedIn) return "Sign in to sync"
        if (!force && !st.autoSyncEnabled) return st.status
        return syncMutex.withLock {
            _isSyncingFlow.value = true
            try {
                SupabaseCloudSync.syncAll(appCtx, AnalyticsDatabase.get(appCtx).dao())
            } finally {
                _isSyncingFlow.value = false
                refreshState(appCtx)
            }
        }
    }
}
