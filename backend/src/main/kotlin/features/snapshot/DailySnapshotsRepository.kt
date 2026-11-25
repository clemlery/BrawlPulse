package com.brawlpulse.api.features.snapshot

interface DailySnapshotsRepository {

    /** Today's snapshot of [playerId]; a second call on the same day is ignored. */
    suspend fun addDailySnapshot(playerId: Int, stats: SnapshotStats)

    suspend fun deleteAllSnapshots(playerId: Int)

    /** Snapshots of the tracked player [playerId] (tracked_players.id), oldest first. */
    suspend fun getAllSnapshots(playerId: Int): List<DailySnapshot>
}
