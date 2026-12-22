package dev.tvsopen.transport

import dev.tvsopen.log.Log
import dev.tvsopen.protocol.VehicleModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A started piece of link work: the per-link collectors, a retry, a close. */
interface LinkTask {
    val isActive: Boolean
    fun cancel()
}

/**
 * Where [LinkController] starts asynchronous work. Production is
 * [CoroutineLinkScheduler] on the service scope; a JVM test runs a manual
 * clock.
 */
internal interface LinkScheduler {
    /** Run [block] off the caller's stack. Non-cancellable work survives scope cancellation. */
    fun launch(nonCancellable: Boolean = false, block: suspend () -> Unit): LinkTask

    /**
     * Start a task that first calls [onStart] with its own handle, then waits
     * [delayMs], then runs [block] unless it was cancelled meanwhile.
     *
     * [onStart] hands the task its own handle, so [block] can tell whether the
     * pending reference still points at it. See [LinkController.scheduleReconnect].
     */
    fun launchDelayed(delayMs: Long, onStart: (LinkTask) -> Unit, block: () -> Unit): LinkTask
}

/** A [Job] as a [LinkTask]. Equal when the jobs are the same job. */
internal data class JobTask(val job: Job) : LinkTask {
    override val isActive: Boolean get() = job.isActive
    override fun cancel() = job.cancel()
}

/**
 * The scheduler `RideService` has always used: a coroutine on its scope.
 *
 * [launchDelayed] hands the coroutine its own handle, then waits on `delay`
 * and runs the block, so a cancel at any point in the wait stops it.
 */
internal class CoroutineLinkScheduler(private val scope: CoroutineScope) : LinkScheduler {
    override fun launch(nonCancellable: Boolean, block: suspend () -> Unit): LinkTask =
        JobTask(
            if (nonCancellable) scope.launch(NonCancellable) { block() } else scope.launch { block() },
        )

    override fun launchDelayed(delayMs: Long, onStart: (LinkTask) -> Unit, block: () -> Unit): LinkTask =
        JobTask(
            scope.launch {
                onStart(JobTask(coroutineContext[Job]!!))
                delay(delayMs)
                block()
            },
        )
}

/** The log lines the link writes, under the `RideService` tag they have always carried. */
internal interface LinkLog {
    fun d(msg: String)
    fun i(msg: String)
    fun w(msg: String)
    fun e(msg: String)
}

/** Production [LinkLog]: the app logger, tag `RideService`, so device logs read as before. */
internal object RideServiceLog : LinkLog {
    private const val TAG = "RideService"
    override fun d(msg: String) { Log.d(TAG, msg) }
    override fun i(msg: String) { Log.i(TAG, msg) }
    override fun w(msg: String) { Log.w(TAG, msg) }
    override fun e(msg: String) { Log.e(TAG, msg) }
}

/**
 * One link's worth of service-side work, created by [LinkHost.prepareLink]
 * before the transport is asked to connect: the driver, the nav bridge and
 * their collectors, all bound to this link and no other.
 */
internal interface LinkSession {
    /**
     * Launch the per-link collectors. The state collector forwards every value
     * of the transport's state to [onState]; cancelling the returned task
     * stops them all.
     */
    fun start(onState: suspend (ConnectionState) -> Unit): LinkTask

    /**
     * The link reached CONNECTED: notification, wake lock, nav, greeting, alert
     * replay, keepalive. Suspends inside the state collector, as it always
     * did: the alert replay is written before the keepalive starts.
     */
    suspend fun onConnected()

    /** The link dropped: wake lock, this link's bridge loops, parked spot, notification. */
    fun onDisconnected()
}

/**
 * What the link asks of the service around it. Each method is one statement
 * (or one fixed group) that `RideService` used to run inline at that point.
 */
// One method per side effect, so a test fake can record their exact order;
// grouping them would hide the ordering the move had to preserve.
@Suppress("TooManyFunctions")
internal interface LinkHost {
    fun enterForeground()
    fun rememberConnection(address: String, model: VehicleModel)
    fun publish(state: ConnectionState, model: VehicleModel, address: String?)
    /** The connection state the UI currently shows (`Session.connection`). */
    fun publishedState(): ConnectionState
    fun notify(text: String)
    /** `bridge?.stopKeepalive(); bridge?.stopNavigation()` on the current bridge. */
    fun stopBridgeLoops()
    fun releaseWakeLock()
    fun prepareLink(transport: ClusterTransport, model: VehicleModel): LinkSession
    fun recordParked()
    fun forgetDriver()
    fun forgetBridge()
}

/**
 * The link state machine: connect requests, the remembered cluster,
 * unexpected-drop recovery and deliberate disconnect.
 *
 * Moved out of `RideService` without behaviour change; the log lines, the
 * order of every side effect and the reconnect timing are what they were.
 *
 * ## Threading
 *
 * Not confined to one thread, exactly as before the move: [connect] is called
 * on the main thread (intents) and on scheduler threads (a retry, the end of a
 * connection switch); the state collector calls back on a scheduler thread.
 * The flags a retry races on are `@Volatile`, as they were. Confining this to
 * one thread is a behaviour change and belongs in its own commit.
 *
 * @param newTransport called once, on the first connect, as the lazy
 *   `ble ?: ScooterBleService(...)` always was.
 */
internal class LinkController(
    private val newTransport: () -> ClusterTransport,
    private val scheduler: LinkScheduler,
    private val host: LinkHost,
    private val log: LinkLog = RideServiceLog,
    private val passiveAutoConnect: () -> Boolean = { false },
) {
    /** The one transport, created by the first [connect] and reused by every later one. */
    var transport: ClusterTransport? = null
        private set

    private var lastModel: VehicleModel = VehicleModel.DEFAULT_MODEL
    private var lastAddress: String? = null

    /** Parents the per-connection collectors so a reconnect or disconnect
     * cancels them. Without this every connect() added three more collectors
     * on the same flows, and a stale one could restart the *old* bridge's
     * keepalive after it was stopped — duplicate pings. */
    private var linkJob: LinkTask? = null

    /**
     * Unexpected-drop recovery.
     *
     * The cluster drops the link on its own schedule (ignition, range, a stack
     * hiccup) and never reconnects to us. The official app retries with a
     * 5/10/20/40/60-second backoff, capped at ten attempts, and only then
     * gives up. Without it a ride that starts with one drop is over.
     */
    private var reconnectJob: LinkTask? = null
    @Volatile private var reconnectAttempt = 0
    /** Set by [teardown] so a deliberate disconnect does not trigger a retry. */
    @Volatile private var tearingDown = false
    /** Suppresses the old-link disconnect retry while a deliberate switch runs. */
    @Volatile private var switchingConnection = false
    /** True while the current wait uses connectGatt(autoConnect = true). */
    @Volatile private var currentPassive = false
    /** Re-arms a passive wait that is still not connected after a while. */
    private var passiveWatchdog: LinkTask? = null

    /**
     * Connect and begin streaming. Called from the UI once a scooter is picked.
     *
     * Returns false when the link could not even be started (no adapter, bad
     * address, missing permission) — the caller gets "not started" rather than
     * silence, because `transport.connect` itself only returns a Boolean and a
     * SecurityException from `connectGatt` would otherwise kill the service.
     */
    fun connect(address: String, model: VehicleModel, passive: Boolean = false): Boolean {
        // Presence callbacks and the activity's launch auto-connect may race or
        // repeat while a link is already live. Replacing its linkJob would stop
        // the existing collectors and keepalives before transport.connect
        // refuses the duplicate GATT, leaving a connected but inert service.
        val currentTransport = transport
        val currentState = currentTransport?.state?.value
        val linkActive = currentState == ConnectionState.CONNECTED ||
            currentState == ConnectionState.CONNECTING
        if (linkActive) {
            if (lastAddress.equals(address, ignoreCase = true) && lastModel == model) {
                if (currentState == ConnectionState.CONNECTING && currentPassive && !passive) {
                    // A passive wait is only listening for the cluster to
                    // advertise. An explicit active request (scan pick, tap)
                    // wants the link now, so replace the passive client.
                    log.i("active connect requested while waiting passively; reconnecting actively")
                    return restartActively(address, model)
                }
                log.i("connection to requested cluster already active; keeping it")
                return true
            }
            if (switchingConnection) {
                log.i("connection switch already in progress; ignoring duplicate request")
                return true
            }
            // A different selection must close the old GATT before connectGatt
            // can succeed. Previously the old collectors were cancelled first,
            // but the transport rejected the new connection as already active.
            linkJob?.cancel()
            linkJob = null
            host.stopBridgeLoops()
            host.releaseWakeLock()
            reconnectJob?.cancel()
            reconnectJob = null
            passiveWatchdog?.cancel()
            passiveWatchdog = null
            tearingDown = false
            switchingConnection = true
            lastModel = model
            lastAddress = address
            host.rememberConnection(address, model)
            host.publish(ConnectionState.CONNECTING, model, address)
            host.notify("Switching to ${model.displayName}…")
            scheduler.launch {
                try {
                    runCatching { currentTransport?.disconnect() }
                        .onFailure { log.w("old link close failed: ${it.message}") }
                } finally {
                    switchingConnection = false
                }
                connect(address, model)
            }
            log.i("switching connection to ${model.displayName}")
            return true
        }
        // Stop the previous link first: same scope, so a second connect without
        // this leaves both keepalive loops running and the cluster gets double
        // pings.
        linkJob?.cancel()
        linkJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        passiveWatchdog?.cancel()
        passiveWatchdog = null
        reconnectAttempt = 0
        tearingDown = false
        currentPassive = passive
        host.stopBridgeLoops()

        // By now the permissions the service was refused at startup have been
        // granted, so the foreground notification can go up properly.
        host.enterForeground()
        val transport = this.transport ?: newTransport().also { this.transport = it }
        val session = host.prepareLink(transport, model)
        lastModel = model
        lastAddress = address
        host.rememberConnection(address, model)

        host.publish(ConnectionState.CONNECTING, model, address)
        log.i(
            if (passive) "waiting passively for ${model.displayName} at $address"
            else "connecting to ${model.displayName} at $address",
        )
        host.notify(
            if (passive) "Waiting for ${model.displayName}…"
            else "Connecting to ${model.displayName}…",
        )

        val started = try {
            transport.connect(address, autoConnect = passive)
        } catch (e: SecurityException) {
            log.e("connect refused (permission?): ${e.message}")
            false
        }
        if (!started) {
            // The three causes need saying apart. "link already active or
            // address rejected" was two unrelated failures in one string, and
            // the dead-link one — a GATT client left over from a previous
            // session — looked like a transient no-op rather than the reason the
            // app could not reconnect all day.
            val alreadyUp = host.publishedState() == ConnectionState.CONNECTED
            val reason = when {
                !transport.hasAdapter -> "no Bluetooth adapter"
                alreadyUp -> "already connected"
                else -> "address rejected, or a stale GATT client is still held"
            }
            log.w("connect not started: $reason")
            host.notify("Could not start connection ($reason)")
            host.publish(ConnectionState.DISCONNECTED, model, address)
            // A passive connect that could not even be registered (a stale
            // client still held, the stack busy) must try again later instead
            // of ending the background wait silently.
            if (passive && passiveAutoConnect()) {
                schedulePassiveWatchdog(address, model, PASSIVE_RETRY_MS)
            }
            return false
        }

        linkJob = session.start { st -> onTransportState(st, model, address, session) }
        if (passive) schedulePassiveWatchdog(address, model, PASSIVE_WATCHDOG_MS)
        return true
    }

    /**
     * The state collector's body. The bridge keeps its own HUD counters, so the
     * session mirrors them; here the link only publishes, counts and retries.
     */
    private suspend fun onTransportState(
        st: ConnectionState,
        model: VehicleModel,
        address: String,
        session: LinkSession,
    ) {
        host.publish(st, model, address)
        log.d("state -> $st")
        when (st) {
            ConnectionState.CONNECTED -> {
                // The passive wait is over: a watchdog re-arm now would close a
                // live link.
                passiveWatchdog?.cancel()
                passiveWatchdog = null
                currentPassive = false
                // Reset at the GATT connect, before service discovery, and
                // only when this collector sees it.
                reconnectAttempt = 0
                session.onConnected()
            }
            ConnectionState.DISCONNECTED -> {
                passiveWatchdog?.cancel()
                passiveWatchdog = null
                session.onDisconnected()
                scheduleReconnect(address, model)
            }
            else -> Unit
        }
    }

    /**
     * Retry an unexpected drop.
     *
     * With auto-connect on, the background path is passive BLE
     * (`connectGatt(autoConnect = true)`): a couple of quick active attempts
     * cover a transient drop while the cluster is still on, then the link waits
     * for the cluster to advertise again — the scooter may be off for hours.
     * With auto-connect off the official 10-attempt backoff runs unchanged and
     * then stops; a deliberate disconnect never reaches here because
     * [teardown] sets [tearingDown].
     *
     * Launched on the scheduler, not on `linkJob`: [connect] cancels
     * `linkJob`, so a retry launched inside it would cancel itself the moment
     * it fired.
     */
    private fun scheduleReconnect(address: String, model: VehicleModel) {
        if (tearingDown || switchingConnection) return
        if (reconnectJob?.isActive == true) return
        val autoConnect = passiveAutoConnect()
        if (currentPassive && autoConnect) {
            // A passive connect attempt failed (GATT status != 0) or the link
            // dropped right after a passive connect. Do not fall back into the
            // active retry loop: the scooter is off, so just arm the watchdog
            // to register a fresh passive wait.
            log.i("passive link failed; re-arming passive wait")
            schedulePassiveWatchdog(address, model, PASSIVE_RETRY_MS)
            return
        }
        val maxActive = if (autoConnect) PASSIVE_ACTIVE_RETRIES else ReconnectPolicy.MAX_ATTEMPTS
        if (reconnectAttempt >= maxActive) {
            if (autoConnect) {
                if (transport?.state?.value == ConnectionState.CONNECTING && !currentPassive) {
                    // An active attempt is still in flight; its own CONNECTED or
                    // timeout decides, and a timeout re-enters here.
                    log.i("active retries done; waiting for the in-flight attempt")
                    return
                }
                log.i("active retries exhausted; switching to passive BLE auto-connect")
                connect(address, model, passive = true)
                return
            }
            log.w("giving up after ${ReconnectPolicy.MAX_ATTEMPTS} reconnect attempts; waiting on CompanionDeviceService")
            return
        }
        val attempt = reconnectAttempt
        reconnectAttempt++
        val wait = ReconnectPolicy.delayMs(attempt)
        log.i("unexpected drop; reconnect ${attempt + 1}/$maxActive in ${wait}ms")
        var self: LinkTask? = null
        reconnectJob = scheduler.launchDelayed(wait, onStart = { self = it }) {
            // No longer "pending" once it fires: clear the reference so the
            // re-arm below is not refused as already pending, and a
            // CONNECTING-but-stuck attempt keeps retrying. It is cleared here,
            // not when the wait starts: cleared then, nothing could cancel a
            // waiting retry, and a pick of another cluster during the wait was
            // switched back when it fired (seen on a phone, 2026-12-15).
            if (reconnectJob == self) reconnectJob = null
            // The rider picked another cluster since this was scheduled.
            if (!address.equals(lastAddress, ignoreCase = true) || model != lastModel) return@launchDelayed
            if (transport?.state?.value == ConnectionState.CONNECTED) return@launchDelayed
            val attemptBefore = reconnectAttempt
            connect(address, model)
            // connect() clears the counter for a deliberate new link. This was
            // a retry, so restore the escalated value or every retry fires
            // after 5 s and the give-up limit is never reached. Re-arm when a
            // reconnect could not even start — otherwise retrying stops dead.
            if (transport?.state?.value != ConnectionState.CONNECTED) {
                reconnectAttempt = attemptBefore
                if (!tearingDown) scheduleReconnect(address, model)
            }
        }
    }

    /**
     * Replace a passive wait with an immediate active connect.
     *
     * Used when the user asks for the link now (picking the cluster, toggling
     * auto-connect on) while the service is sitting in a passive wait: the old
     * passive GATT client must be closed before `connectGatt` can be called
     * again, so the close and the reconnect run as one scheduler task.
     */
    private fun restartActively(address: String, model: VehicleModel): Boolean {
        val currentTransport = transport ?: return connect(address, model, passive = false)
        linkJob?.cancel()
        linkJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        passiveWatchdog?.cancel()
        passiveWatchdog = null
        host.stopBridgeLoops()
        host.releaseWakeLock()
        tearingDown = false
        switchingConnection = true
        reconnectAttempt = 0
        lastModel = model
        lastAddress = address
        host.rememberConnection(address, model)
        host.publish(ConnectionState.CONNECTING, model, address)
        host.notify("Connecting to ${model.displayName}…")
        scheduler.launch {
            try {
                runCatching { currentTransport.disconnect() }
                    .onFailure { log.w("old link close failed: ${it.message}") }
            } finally {
                switchingConnection = false
            }
            connect(address, model, passive = false)
        }
        return true
    }

    /**
     * Re-arm a passive wait that has not connected after [delayMs].
     *
     * `connectGatt(autoConnect = true)` has no timeout: if the Bluetooth stack
     * drops the registration silently (adapter reset, OEM power management) the
     * link would sit CONNECTING forever with nothing listening. Closing the
     * stale client and registering a fresh passive connect is cheap and makes
     * the background wait self-healing.
     */
    private fun schedulePassiveWatchdog(address: String, model: VehicleModel, delayMs: Long) {
        passiveWatchdog?.cancel()
        passiveWatchdog = null
        if (!currentPassive) return
        var self: LinkTask? = null
        passiveWatchdog = scheduler.launchDelayed(delayMs, onStart = { self = it }) {
            if (passiveWatchdog == self) passiveWatchdog = null
            if (!currentPassive || tearingDown || switchingConnection) return@launchDelayed
            if (!address.equals(lastAddress, ignoreCase = true) || model != lastModel) return@launchDelayed
            if (transport?.state?.value == ConnectionState.CONNECTED) return@launchDelayed
            if (!passiveAutoConnect()) {
                log.i("passive wait stopped: auto-connect is off")
                return@launchDelayed
            }
            log.i("passive wait watchdog fired; re-arming BLE auto-connect")
            rearmPassive(address, model)
        }
    }

    /** Close a stale passive GATT client (if any) and wait passively again. */
    private fun rearmPassive(address: String, model: VehicleModel) {
        val currentTransport = transport
        if (currentTransport != null && currentTransport.state.value != ConnectionState.DISCONNECTED) {
            linkJob?.cancel()
            linkJob = null
            host.stopBridgeLoops()
            switchingConnection = true
            scheduler.launch {
                try {
                    runCatching { currentTransport.disconnect() }
                        .onFailure { log.w("old link close failed: ${it.message}") }
                } finally {
                    switchingConnection = false
                }
                connect(address, model, passive = true)
            }
        } else {
            connect(address, model, passive = true)
        }
    }

    /** Deliberate disconnect: no retry, and the UI is told at once. */
    fun teardown() {
        tearingDown = true
        currentPassive = false
        reconnectJob?.cancel()
        reconnectJob = null
        passiveWatchdog?.cancel()
        passiveWatchdog = null
        host.recordParked()
        linkJob?.cancel()
        linkJob = null
        host.stopBridgeLoops()
        host.releaseWakeLock()
        host.forgetDriver()
        // The state collector is gone with linkJob, so publish the disconnect
        // explicitly — otherwise the UI keeps showing the old link as live.
        host.publish(ConnectionState.DISCONNECTED, lastModel, lastAddress)
        // ScooterBleService.disconnect() is suspend so it can take the write
        // mutex. NonCancellable, because onDestroy cancels the scope right
        // after this and a plain child would die before the GATT client closed.
        val transport = transport
        if (transport != null) {
            scheduler.launch(nonCancellable = true) {
                runCatching { transport.disconnect() }
                    .onFailure { log.w("disconnect failed: ${it.message}") }
            }
        }
        host.forgetBridge()
    }

    private companion object {
        /** Quick active attempts after a drop before switching to passive. */
        const val PASSIVE_ACTIVE_RETRIES = 2

        /** How long a passive wait may sit without connecting before re-arming. */
        const val PASSIVE_WATCHDOG_MS = 600_000L

        /** Retry delay when a passive connect could not even be registered. */
        const val PASSIVE_RETRY_MS = 30_000L
    }
}
