package com.brawlpulse.api.features.snapshot

import com.brawlpulse.api.features.player.Player
import com.brawlpulse.api.features.player.PlayerRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.minutes
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Takes one snapshot per tracked player, with at most [concurrency] players in
 * flight. The request rate itself is bounded by the RateLimiter shared through
 * BrawlhallaDao (2 v1 calls per player): 10 000 players at 1 500 requests / 5 min
 * take about 67 minutes, a bit more with retries.
 *
 * Players that failed are tried again once, after [retryPassDelay], so a few
 * minutes of API instability do not cost them the day's snapshot.
 */
class DailySnapshotJob(
    private val playerRepository: PlayerRepository,
    private val dailySnapshotsService: DailySnapshotsService,
    private val concurrency: Int = DEFAULT_CONCURRENCY,
    private val retryPassDelay: kotlin.time.Duration = DEFAULT_RETRY_PASS_DELAY
) {
    private val logger = LoggerFactory.getLogger(DailySnapshotJob::class.java)
    private val running = AtomicBoolean(false)
    private val processed = AtomicInteger()
    @Volatile private var total = 0

    /** Progress of the current run (first pass), or of the last one when idle. */
    fun status() = SnapshotJobStatus(running.get(), processed.get(), total)

    init {
        require(concurrency > 0) { "concurrency must be positive" }
    }

    /**
     * Snapshots every tracked player or, with [resumeSince], only those without a
     * snapshot dated [resumeSince] or later (to finish an interrupted run).
     * Returns false without doing anything when a run is already in progress.
     */
    suspend fun runDailySnapshot(resumeSince: LocalDate? = null): Boolean {
        if (!running.compareAndSet(false, true)) {
            logger.warn("Daily snapshot job already running – skipped")
            return false
        }
        try {
            snapshotAllPlayers(resumeSince)
        } finally {
            running.set(false)
        }
        return true
    }

    private suspend fun snapshotAllPlayers(resumeSince: LocalDate?) {
        val players = if (resumeSince == null) playerRepository.getAllPlayers()
            else playerRepository.getPlayersWithoutSnapshotSince(resumeSince)
        total = players.size
        processed.set(0)
        logger.info(
            "Daily snapshot job started – {} players{}, concurrency={}",
            players.size, resumeSince?.let { " without snapshot since $it (resume)" } ?: " tracked", concurrency
        )
        val startedAt = System.nanoTime()

        val failedFirstPass = snapshot(players, finalAttempt = false)
        var failed = failedFirstPass
        if (failedFirstPass.isNotEmpty()) {
            logger.warn(
                "Daily snapshot first pass – {} player(s) failed, retrying them in {}",
                failedFirstPass.size, retryPassDelay
            )
            delay(retryPassDelay)
            failed = snapshot(failedFirstPass, finalAttempt = true)
        }

        val elapsed = Duration.ofNanos(System.nanoTime() - startedAt)
        logger.info(
            "Daily snapshot job finished – succeeded={} failed={} in {}m{}s",
            players.size - failed.size, failed.size, elapsed.toMinutes(), elapsed.toSecondsPart()
        )
    }

    /** Snapshots [players] and returns those that failed. */
    private suspend fun snapshot(players: List<Player>, finalAttempt: Boolean): List<Player> {
        val failed = ConcurrentLinkedQueue<Player>()
        val done = AtomicInteger()
        val semaphore = Semaphore(concurrency)

        coroutineScope {
            for (player in players) {
                launch {
                    semaphore.withPermit {
                        try {
                            val stats = dailySnapshotsService.fetchStats(player.brawlhallaId)
                            dailySnapshotsService.saveSnapshot(player.id, stats)
                            logger.debug(
                                "Snapshot saved – player='{}' brawlhallaId={}",
                                player.currentName, player.brawlhallaId
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            failed += player
                            if (finalAttempt) {
                                logger.error(
                                    "Snapshot failed – player='{}' brawlhallaId={}: {}",
                                    player.currentName, player.brawlhallaId, e.message, e
                                )
                            } else {
                                logger.warn(
                                    "Snapshot failed, will retry – player='{}' brawlhallaId={}: {}",
                                    player.currentName, player.brawlhallaId, e.message
                                )
                            }
                        }
                        if (!finalAttempt) processed.incrementAndGet()
                        val count = done.incrementAndGet()
                        if (count % PROGRESS_EVERY == 0) {
                            logger.info("Daily snapshot progress – {}/{} players", count, players.size)
                        }
                    }
                }
            }
        }
        return failed.toList()
    }

    suspend fun scheduleDaily() {
        while (true) {
            val now = ZonedDateTime.now(ZoneOffset.UTC)
            var next = now.toLocalDate().atTime(2, 0).atZone(ZoneOffset.UTC)
            if (!next.isAfter(now)) next = next.plusDays(1)

            val delayMs = Duration.between(now, next).toMillis()
            logger.info("Next daily snapshot scheduled at {} (in {}s)", next, delayMs / 1000)
            delay(delayMs)

            try {
                runDailySnapshot()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("Daily snapshot job crashed unexpectedly: {}", e.message, e)
            }
        }
    }

    companion object {
        // ~1 s per v1 call: 4 players in flight stay close to the limiter's 5 req/s.
        const val DEFAULT_CONCURRENCY = 4
        val DEFAULT_RETRY_PASS_DELAY = 2.minutes
        private const val PROGRESS_EVERY = 500
    }
}

data class SnapshotJobStatus(val running: Boolean, val processed: Int, val total: Int)
