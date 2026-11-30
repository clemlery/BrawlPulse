package com.brawlpulse.api.features.dashboard

import java.time.LocalDate

data class RatingBucket(val from: Int, val count: Int)

data class DailyCount(val date: LocalDate, val count: Int)

data class Overview(
    val trackedPlayers: Int,
    val playersWithSnapshot: Int,
    val unrankedPlayers: Int,
    val snapshotDays: Int,
    val lastSnapshotDate: LocalDate?,
    val snapshotsPerDay: List<DailyCount>,
    val ratingDistribution: List<RatingBucket>
)

/**
 * A tracked player with its latest snapshot (null fields when it has none yet) and
 * the deltas between its first snapshot in the period and the latest one (null
 * until the period holds two snapshot days).
 */
data class PlayerRow(
    val brawlhallaId: Int,
    val name: String,
    val lastSnapshotDate: LocalDate?,
    val rating: Int?,
    val peakRating: Int?,
    val wins: Int?,
    val games: Int?,
    val ratingDelta: Int?,
    val winsDelta: Int?,
    val gamesDelta: Int?,
    val snapshotCount: Int
)

data class PlayerPage(val total: Int, val players: List<PlayerRow>)

enum class PlayerSort(val sql: String) {
    RATING("rating"),
    PEAK_RATING("peak_rating"),
    GAMES("games"),
    NAME("lower(current_name)"),
    RATING_DELTA("rating_delta"),
    GAMES_DELTA("games_delta");

    companion object {
        private val byParam = mapOf(
            "rating" to RATING,
            "peakRating" to PEAK_RATING,
            "games" to GAMES,
            "name" to NAME,
            "ratingDelta" to RATING_DELTA,
            "gamesDelta" to GAMES_DELTA
        )

        fun fromParam(value: String?): PlayerSort? = if (value == null) RATING else byParam[value]
    }
}

data class PlayerQuery(
    val since: LocalDate,
    val search: String?,
    val sort: PlayerSort,
    val descending: Boolean,
    val limit: Int,
    val offset: Int
)
