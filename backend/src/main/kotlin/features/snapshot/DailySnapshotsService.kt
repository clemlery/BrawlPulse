package com.brawlpulse.api.features.snapshot

import com.brawlpulse.api.infrastructure.brawlhalla.BrawlhallaDao
import com.brawlpulse.api.infrastructure.brawlhalla.NotFoundException
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * @param notFoundRetryDelays pauses before retrying a v1 404. Observed on 2026-11-25:
 * the v1 API intermittently answers "404 Player not found" for existing players
 * (bursts of a few seconds, no 429, no rate-limit header), so a 404 is only
 * trusted once it survives these retries.
 */
open class DailySnapshotsService(
    private val dailySnapshotsRepository: DailySnapshotsRepository,
    private val bhClient: BrawlhallaDao,
    private val notFoundRetryDelays: List<Duration> = DEFAULT_NOT_FOUND_RETRY_DELAYS
) {

    /**
     * Two v1 calls: mode=all has no rating, mode=ranked_1v1 has no all-modes totals.
     * Throws [NotFoundException] when the Brawlhalla ID does not exist.
     */
    open suspend fun fetchStats(
        brawlhallaId: Int,
        notFoundRetryDelays: List<Duration> = this.notFoundRetryDelays
    ): SnapshotStats {
        // mode=all first: a 404 there means the player does not exist, while a 404
        // on ranked_1v1 afterwards only means no ranked 1v1 game this season.
        val all = retryingNotFound(notFoundRetryDelays) { bhClient.getPlayerStatsAllV1(brawlhallaId) }
        // Retried too: a spurious 404 here would store a 0 rating and break the series.
        val ranked = try {
            retryingNotFound(notFoundRetryDelays) { bhClient.getPlayerStatsRanked1v1V1(brawlhallaId) }
        } catch (e: NotFoundException) {
            null
        }
        return SnapshotStats(
            brawlhallaId = brawlhallaId,
            name = all.name,
            wins = all.wins,
            games = all.games,
            rating = ranked?.rating ?: 0,
            peakRating = ranked?.peakRating ?: 0,
            legendsRaw = all.legends
        )
    }

    open suspend fun saveSnapshot(playerId: Int, stats: SnapshotStats) {
        dailySnapshotsRepository.addDailySnapshot(playerId, stats)
    }

    private suspend fun <T> retryingNotFound(delays: List<Duration>, block: suspend () -> T): T {
        for (pause in delays) {
            try {
                return block()
            } catch (e: NotFoundException) {
                delay(pause)
            }
        }
        return block()
    }

    companion object {
        val DEFAULT_NOT_FOUND_RETRY_DELAYS = listOf(2.seconds, 5.seconds, 15.seconds)
    }
}
