package com.brawlpulse.api.infrastructure.brawlhalla

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration

/**
 * Sliding-window rate limiter shared by coroutines: at most [maxRequests]
 * permits are granted within any [window]. [acquire] suspends until a permit
 * is free.
 *
 * [clock] (nanoseconds) and [sleep] (nanoseconds) are injectable for tests.
 */
class RateLimiter(
    private val maxRequests: Int,
    window: Duration,
    private val clock: () -> Long = System::nanoTime,
    private val sleep: suspend (Long) -> Unit = { nanos -> delay((nanos + 999_999) / 1_000_000) }
) {
    init {
        require(maxRequests > 0) { "maxRequests must be positive" }
        require(window.isPositive()) { "window must be positive" }
    }

    private val windowNanos = window.inWholeNanoseconds
    private val mutex = Mutex()
    private val grants = ArrayDeque<Long>()

    suspend fun acquire() {
        while (true) {
            val waitNanos = mutex.withLock {
                val now = clock()
                while (grants.isNotEmpty() && now - grants.first() >= windowNanos) grants.removeFirst()
                if (grants.size < maxRequests) {
                    grants.addLast(now)
                    return
                }
                windowNanos - (now - grants.first())
            }
            // Sleep outside the lock so other coroutines can check in meanwhile.
            sleep(waitNanos)
        }
    }
}
