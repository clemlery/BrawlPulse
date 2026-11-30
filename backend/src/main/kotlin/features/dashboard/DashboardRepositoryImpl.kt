package com.brawlpulse.api.features.dashboard

import com.brawlpulse.api.plugins.dbQuery
import org.jetbrains.exposed.sql.IColumnType
import org.jetbrains.exposed.sql.IntegerColumnType
import org.jetbrains.exposed.sql.TextColumnType
import org.jetbrains.exposed.sql.javatime.JavaLocalDateColumnType
import org.jetbrains.exposed.sql.statements.StatementType
import org.jetbrains.exposed.sql.transactions.TransactionManager
import java.sql.ResultSet
import java.time.LocalDate

/**
 * Read-only aggregates for the dashboard, in plain SQL: DISTINCT ON and window
 * functions have no Exposed DSL equivalent. User input only ever reaches the
 * queries as bound parameters; ORDER BY comes from the [PlayerSort] whitelist.
 */
class DashboardRepositoryImpl : DashboardRepository {

    override suspend fun getOverview(snapshotDaysShown: Int): Overview = dbQuery {
        val trackedPlayers = single("SELECT count(*) FROM tracked_players") { it.getInt(1) }!!

        val (withSnapshot, unranked) = single(
            """
            $LATEST
            SELECT count(*), count(*) FILTER (WHERE rating = 0) FROM latest
            """
        ) { it.getInt(1) to it.getInt(2) }!!

        val snapshotDays = single("SELECT count(DISTINCT snapshot_date) FROM daily_snapshots") { it.getInt(1) }!!

        val perDay = list(
            """
            SELECT snapshot_date, count(*) FROM daily_snapshots
            GROUP BY snapshot_date ORDER BY snapshot_date DESC LIMIT ?
            """,
            listOf(IntegerColumnType() to snapshotDaysShown)
        ) { DailyCount(it.getDate(1).toLocalDate(), it.getInt(2)) }.reversed()

        // Unranked players (rating 0) are left out of the distribution.
        val distribution = list(
            """
            $LATEST
            SELECT (rating / $BUCKET_SIZE) * $BUCKET_SIZE AS bucket, count(*)
            FROM latest WHERE rating > 0
            GROUP BY bucket ORDER BY bucket
            """
        ) { RatingBucket(it.getInt(1), it.getInt(2)) }

        Overview(
            trackedPlayers = trackedPlayers,
            playersWithSnapshot = withSnapshot,
            unrankedPlayers = unranked,
            snapshotDays = snapshotDays,
            lastSnapshotDate = perDay.lastOrNull()?.date,
            snapshotsPerDay = perDay,
            ratingDistribution = distribution
        )
    }

    override suspend fun getPlayers(query: PlayerQuery): PlayerPage = dbQuery {
        val searchArgs = mutableListOf<Pair<IColumnType<*>, Any?>>()
        val where = if (query.search.isNullOrBlank()) "" else {
            searchArgs += TextColumnType() to "%${escapeLike(query.search.trim())}%"
            "WHERE tp.current_name ILIKE ?"
        }

        val total = single("SELECT count(*) FROM tracked_players tp $where", searchArgs) { it.getInt(1) }!!

        val direction = if (query.descending) "DESC" else "ASC"
        val rows = list(
            """
            $LATEST,
            earliest AS (
                SELECT DISTINCT ON (player_id) player_id, snapshot_date, rating, wins, games
                FROM daily_snapshots
                WHERE snapshot_date >= ?
                ORDER BY player_id, snapshot_date ASC
            ),
            counts AS (
                SELECT player_id, count(*) AS n FROM daily_snapshots GROUP BY player_id
            ),
            player_rows AS (
                SELECT tp.brawlhalla_id, tp.current_name,
                       l.snapshot_date AS last_date, l.rating, l.peak_rating, l.wins, l.games,
                       CASE WHEN e.snapshot_date < l.snapshot_date THEN l.rating - e.rating END AS rating_delta,
                       CASE WHEN e.snapshot_date < l.snapshot_date THEN l.wins - e.wins END AS wins_delta,
                       CASE WHEN e.snapshot_date < l.snapshot_date THEN l.games - e.games END AS games_delta,
                       COALESCE(c.n, 0) AS snapshot_count
                FROM tracked_players tp
                LEFT JOIN latest l ON l.player_id = tp.id
                LEFT JOIN earliest e ON e.player_id = tp.id
                LEFT JOIN counts c ON c.player_id = tp.id
                $where
            )
            SELECT * FROM player_rows
            ORDER BY ${query.sort.sql} $direction NULLS LAST, brawlhalla_id
            LIMIT ? OFFSET ?
            """,
            listOf<Pair<IColumnType<*>, Any?>>(JavaLocalDateColumnType() to query.since) +
                searchArgs +
                listOf(IntegerColumnType() to query.limit, IntegerColumnType() to query.offset)
        ) { rs ->
            PlayerRow(
                brawlhallaId = rs.getInt("brawlhalla_id"),
                name = rs.getString("current_name"),
                lastSnapshotDate = rs.getDate("last_date")?.toLocalDate(),
                rating = rs.intOrNull("rating"),
                peakRating = rs.intOrNull("peak_rating"),
                wins = rs.intOrNull("wins"),
                games = rs.intOrNull("games"),
                ratingDelta = rs.intOrNull("rating_delta"),
                winsDelta = rs.intOrNull("wins_delta"),
                gamesDelta = rs.intOrNull("games_delta"),
                snapshotCount = rs.getInt("snapshot_count")
            )
        }
        PlayerPage(total, rows)
    }

    private fun <T> list(
        sql: String,
        args: List<Pair<IColumnType<*>, Any?>> = emptyList(),
        map: (ResultSet) -> T
    ): List<T> = TransactionManager.current().exec(
        sql.trimIndent(),
        args,
        // Exposed guesses the type from the first keyword and would run "WITH ..." as an update.
        explicitStatementType = StatementType.SELECT
    ) { rs ->
        buildList { while (rs.next()) add(map(rs)) }
    } ?: emptyList()

    private fun <T> single(
        sql: String,
        args: List<Pair<IColumnType<*>, Any?>> = emptyList(),
        map: (ResultSet) -> T
    ): T? = list(sql, args, map).firstOrNull()

    private fun ResultSet.intOrNull(column: String): Int? = getInt(column).takeUnless { wasNull() }

    private fun escapeLike(value: String) =
        value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private companion object {
        const val BUCKET_SIZE = 100

        /** Latest snapshot of every player (uses idx_player_id_snapshot_date). */
        const val LATEST = """
            WITH latest AS (
                SELECT DISTINCT ON (player_id) player_id, snapshot_date, rating, peak_rating, wins, games
                FROM daily_snapshots
                ORDER BY player_id, snapshot_date DESC
            )"""
    }
}
