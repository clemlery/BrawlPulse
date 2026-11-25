package com.brawlpulse.api.features.snapshot

import com.brawlpulse.api.infrastructure.brawlhalla.models.PlayerStatsGlobal
import com.brawlpulse.api.infrastructure.brawlhalla.models.PlayerStatsRanked

interface DailySnapshotsRepository {

    suspend fun addDailySnapshot(id: Int, playerStatsGlobal: PlayerStatsGlobal, playerStatsRanked: PlayerStatsRanked)

    suspend fun deleteAllSnapshots(playerId: Int)

    /** Snapshots of the tracked player [playerId] (tracked_players.id), oldest first. */
    suspend fun getAllSnapshots(playerId: Int): List<DailySnapshot>
}
