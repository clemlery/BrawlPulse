package com.brawlpulse.api.infrastructure.brawlhalla

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class RateLimiterTest {

    /** Virtual clock: sleeping only moves time forward. */
    private class FakeTime {
        var now = 0L
        val sleeps = mutableListOf<Long>()
        val clock = { now }
        val sleep: suspend (Long) -> Unit = { nanos -> sleeps += nanos; now += nanos }
    }

    @Test
    fun `grants up to maxRequests without waiting`() = runBlocking {
        val time = FakeTime()
        val limiter = RateLimiter(5, 1.seconds, time.clock, time.sleep)

        repeat(5) { limiter.acquire() }

        assertEquals(emptyList(), time.sleeps)
    }

    @Test
    fun `waits until the oldest grant leaves the window`() = runBlocking {
        val time = FakeTime()
        val limiter = RateLimiter(2, 10.seconds, time.clock, time.sleep)

        limiter.acquire()            // t = 0
        time.now = 4.seconds.inWholeNanoseconds
        limiter.acquire()            // t = 4s
        limiter.acquire()            // must wait for t = 10s

        assertEquals(listOf(6.seconds.inWholeNanoseconds), time.sleeps)
        assertEquals(10.seconds.inWholeNanoseconds, time.now)
    }

    @Test
    fun `never grants more than maxRequests in any window`() = runBlocking {
        val time = FakeTime()
        val window = 5.minutes.inWholeNanoseconds
        val limiter = RateLimiter(1500, 5.minutes, time.clock, time.sleep)
        val grants = mutableListOf<Long>()

        repeat(4000) {
            limiter.acquire()
            grants += time.now
        }

        for ((i, start) in grants.withIndex()) {
            val inWindow = grants.subList(i, grants.size).takeWhile { it - start < window }.size
            assertTrue(inWindow <= 1500, "$inWindow grants within one window starting at $start")
        }
        // 4 000 grants need at least two full windows of waiting.
        assertTrue(time.now >= 2 * window)
    }

    @Test
    fun `is safe to share between concurrent coroutines`() = runBlocking {
        val time = FakeTime()
        val limiter = RateLimiter(10, 1.seconds, time.clock, time.sleep)

        val granted = (1..25).map { async { limiter.acquire(); time.now } }.awaitAll()

        // 25 permits at 10 per second: the last ones cannot be granted before t = 2s.
        assertEquals(10, granted.count { it < 1.seconds.inWholeNanoseconds })
        assertTrue(granted.max() >= 2.seconds.inWholeNanoseconds)
    }

    @Test
    fun `rejects invalid limits`() {
        assertFailsWith<IllegalArgumentException> { RateLimiter(0, 1.seconds) }
        assertFailsWith<IllegalArgumentException> { RateLimiter(1, 0.seconds) }
    }
}
