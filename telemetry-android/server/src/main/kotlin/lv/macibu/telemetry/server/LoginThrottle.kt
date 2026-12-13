package lv.macibu.telemetry.server

import java.util.concurrent.ConcurrentHashMap

/**
 * Brute-force protection for the login endpoint (in memory: one server process per school is enough).
 * After [freeFailures] consecutive failures a key is locked for [baseLockMs], doubling with every further
 * failure up to [maxLockMs]. A success clears the key. Keys are "login:<name>" and "ip:<address>"; the IP
 * limit is higher because several head units may share one NAT address (or a reverse proxy).
 */
class LoginThrottle(
    private val freeFailures: Int,
    private val baseLockMs: Long = 30_000,
    private val maxLockMs: Long = 15 * 60_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class State(val failures: Int, val lockedUntilMs: Long)
    private val states = ConcurrentHashMap<String, State>()

    /** Milliseconds until [key] may try again, or 0. */
    fun retryAfterMs(key: String): Long = ((states[key]?.lockedUntilMs ?: 0L) - clock()).coerceAtLeast(0)

    fun failure(key: String) {
        states.compute(key) { _, cur ->
            val failures = (cur?.failures ?: 0) + 1
            val over = failures - freeFailures
            val lock = if (over < 0) 0L else (baseLockMs shl over.coerceAtMost(16)).coerceAtMost(maxLockMs)
            State(failures, if (lock > 0) clock() + lock else 0L)
        }
        if (states.size > MAX_KEYS) states.entries.removeIf { it.value.lockedUntilMs < clock() } // bounded memory
    }

    fun success(key: String) { states.remove(key) }

    private companion object { const val MAX_KEYS = 100_000 }
}
