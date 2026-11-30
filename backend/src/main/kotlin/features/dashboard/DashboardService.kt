package com.brawlpulse.api.features.dashboard

import com.brawlpulse.api.features.player.PlayerRepository
import com.brawlpulse.api.features.snapshot.DailySnapshot
import com.brawlpulse.api.features.snapshot.DailySnapshotsRepository
import com.brawlpulse.api.features.stats.periodStart

sealed class GetPlayersResult {
    data class Success(val page: PlayerPage) : GetPlayersResult()
    data class Invalid(val reason: String) : GetPlayersResult()
}

open class DashboardService(
    private val dashboardRepository: DashboardRepository,
    private val playerRepository: PlayerRepository,
    private val dailySnapshotsRepository: DailySnapshotsRepository
) {

    open suspend fun getOverview(): Overview = dashboardRepository.getOverview(SNAPSHOT_DAYS_SHOWN)

    open suspend fun getPlayers(
        period: String,
        search: String?,
        sort: String?,
        order: String?,
        limit: Int,
        offset: Int
    ): GetPlayersResult {
        val since = periodStart(period)
            ?: return GetPlayersResult.Invalid("Invalid period. Supported: 7d, 4w, 6m, 1y, all")
        val playerSort = PlayerSort.fromParam(sort)
            ?: return GetPlayersResult.Invalid("Invalid sort. Supported: rating, peakRating, games, name, ratingDelta, gamesDelta")
        val descending = when (order) {
            null -> playerSort != PlayerSort.NAME
            "desc" -> true
            "asc" -> false
            else -> return GetPlayersResult.Invalid("Invalid order. Supported: asc, desc")
        }
        if (limit !in 1..MAX_PAGE_SIZE || offset < 0) {
            return GetPlayersResult.Invalid("limit must be between 1 and $MAX_PAGE_SIZE, offset must be positive")
        }
        if (search != null && search.length > MAX_SEARCH_LENGTH) {
            return GetPlayersResult.Invalid("Search must be at most $MAX_SEARCH_LENGTH characters")
        }
        return GetPlayersResult.Success(
            dashboardRepository.getPlayers(PlayerQuery(since, search, playerSort, descending, limit, offset))
        )
    }

    /** Snapshots of a tracked player, oldest first; null when it is not tracked. */
    open suspend fun getSnapshots(brawlhallaId: Int): List<DailySnapshot>? {
        val player = playerRepository.getPlayerByBrawlhallaId(brawlhallaId) ?: return null
        return dailySnapshotsRepository.getAllSnapshots(player.id)
    }

    companion object {
        const val SNAPSHOT_DAYS_SHOWN = 90
        const val MAX_PAGE_SIZE = 200
        const val MAX_SEARCH_LENGTH = 64
    }
}
