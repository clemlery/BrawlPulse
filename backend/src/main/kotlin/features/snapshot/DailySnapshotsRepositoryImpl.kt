package com.brawlpulse.api.features.snapshot

import com.brawlpulse.api.plugins.dbQuery
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insertIgnore
import org.jetbrains.exposed.sql.selectAll
import java.time.LocalDate
import java.time.OffsetDateTime

class DailySnapshotsRepositoryImpl : DailySnapshotsRepository {

    // insertIgnore generates INSERT … ON CONFLICT DO NOTHING for PostgreSQL
    override suspend fun addDailySnapshot(
        playerId: Int,
        stats: SnapshotStats
    ): Unit = dbQuery {
        DailySnapshotsTable.insertIgnore {
            it[DailySnapshotsTable.playerId] = playerId
            it[DailySnapshotsTable.snapshotDate] = LocalDate.now()
            it[DailySnapshotsTable.wins] = stats.wins
            it[DailySnapshotsTable.games] = stats.games
            it[DailySnapshotsTable.rating] = stats.rating
            it[DailySnapshotsTable.peakRating] = stats.peakRating
            it[DailySnapshotsTable.legendsRaw] = stats.legendsRaw
            it[DailySnapshotsTable.createdAt] = OffsetDateTime.now()
        }
    }

    override suspend fun deleteAllSnapshots(playerId: Int): Unit = dbQuery {
        DailySnapshotsTable.deleteWhere { DailySnapshotsTable.playerId eq playerId }
    }

    override suspend fun getAllSnapshots(playerId: Int): List<DailySnapshot> = dbQuery {
        DailySnapshotsTable
            .selectAll()
            .where { DailySnapshotsTable.playerId eq playerId }
            .orderBy(DailySnapshotsTable.snapshotDate to SortOrder.ASC)
            .map { row ->
                DailySnapshot(
                    id = row[DailySnapshotsTable.id].value,
                    playerId = row[DailySnapshotsTable.playerId],
                    snapshotDate = row[DailySnapshotsTable.snapshotDate],
                    wins = row[DailySnapshotsTable.wins],
                    games = row[DailySnapshotsTable.games],
                    rating = row[DailySnapshotsTable.rating],
                    peakRating = row[DailySnapshotsTable.peakRating],
                    legendsRaw = row[DailySnapshotsTable.legendsRaw],
                    createdAt = row[DailySnapshotsTable.createdAt]
                )
            }
    }
}
