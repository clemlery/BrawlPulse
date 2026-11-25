package com.brawlpulse.api.features.stats

import com.brawlpulse.api.features.player.PlayerRepository
import com.brawlpulse.api.features.snapshot.DailySnapshotsRepository
import com.brawlpulse.api.features.stats.result.GetPlayerStatsResult
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

open class PlayerStatsService(
    private val playerRepository: PlayerRepository,
    private val dailySnapshotsRepository: DailySnapshotsRepository
) {

    open suspend fun getPlayerStats(brawlhallaId: Int, period: String): GetPlayerStatsResult {
        val player = playerRepository.getPlayerByBrawlhallaId(brawlhallaId)
            ?: return GetPlayerStatsResult.PlayerNotFound

        val allSnapshots = dailySnapshotsRepository.getAllSnapshots(player.id)
        if (allSnapshots.isEmpty()) return GetPlayerStatsResult.NoSnapshots

        val cutoffDate: LocalDate = periodStart(period) ?: return GetPlayerStatsResult.InvalidPeriod

        val inPeriod = allSnapshots.filter { it.snapshotDate >= cutoffDate }
        val snapshots = if (inPeriod.isEmpty()) allSnapshots else inPeriod

        val oldest = snapshots.first()
        val newest = snapshots.last()

        val effectiveDays = ChronoUnit.DAYS.between(oldest.snapshotDate, newest.snapshotDate).toInt() + 1
        val winsDelta = newest.wins - oldest.wins
        val gamesDelta = newest.games - oldest.games
        val winrate = if (gamesDelta > 0) {
            (winsDelta.toDouble() / gamesDelta * 100)
                .toBigDecimal()
                .setScale(1, RoundingMode.HALF_UP)
                .toDouble()
        } else 0.0

        return GetPlayerStatsResult.Success(
            PlayerStats(
                name = player.currentName,
                period = period,
                effectiveDays = effectiveDays,
                winsDelta = winsDelta,
                gamesDelta = gamesDelta,
                winrate = winrate,
                ratingDelta = newest.rating - oldest.rating,
                currentRating = newest.rating,
                snapshotCount = snapshots.size
            )
        )
    }
}
