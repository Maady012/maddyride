package dev.tvsopen.transport

/**
 * The arithmetic of unexpected-drop recovery: how long to wait before each
 * retry, and how many retries there are.
 *
 * Only the table lives here. The attempt counter, the retry job and every
 * decision about when to reset or re-arm stay in [RideService].
 */
internal object ReconnectPolicy {

    /**
     * Official reconnect backoff, seconds: 5, 10, 20, 40, then 60 for the
     * remaining attempts. Indexed by attempt number.
     */
    private val DELAYS_MS = longArrayOf(
        5_000, 10_000, 20_000, 40_000,
        60_000, 60_000, 60_000, 60_000, 60_000, 60_000,
    )

    /** Retries made before giving up. */
    val MAX_ATTEMPTS: Int = DELAYS_MS.size

    /** True once [attempt] (zero-based) is past the last retry. */
    fun isExhausted(attempt: Int): Boolean = attempt >= MAX_ATTEMPTS

    /**
     * Wait before retry number [attempt] (zero-based), in milliseconds.
     *
     * Clamps attempt to the valid index range to avoid ArrayIndexOutOfBoundsException
     * if a caller bypasses isExhausted or passes a negative attempt.
     */
    fun delayMs(attempt: Int): Long = DELAYS_MS[attempt.coerceIn(0, MAX_ATTEMPTS - 1)]
}
