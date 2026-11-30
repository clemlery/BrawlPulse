package com.brawlpulse.api.features.dashboard

import com.brawlpulse.api.features.player.brawlhallaIdParameter
import com.brawlpulse.api.features.snapshot.SnapshotJobStatus
import com.brawlpulse.api.plugins.respondError
import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable

@Serializable
data class SnapshotJobResponse(val running: Boolean, val processed: Int, val total: Int)

@Serializable
data class RatingBucketResponse(val from: Int, val to: Int, val count: Int)

@Serializable
data class DailyCountResponse(val date: String, val count: Int)

@Serializable
data class OverviewResponse(
    val trackedPlayers: Int,
    val playersWithSnapshot: Int,
    val unrankedPlayers: Int,
    val snapshotDays: Int,
    val lastSnapshotDate: String?,
    val snapshotsPerDay: List<DailyCountResponse>,
    val ratingDistribution: List<RatingBucketResponse>,
    val snapshotJob: SnapshotJobResponse
)

@Serializable
data class PlayerRowResponse(
    val brawlhallaId: Int,
    val name: String,
    val lastSnapshotDate: String?,
    val rating: Int?,
    val peakRating: Int?,
    val wins: Int?,
    val games: Int?,
    val ratingDelta: Int?,
    val winsDelta: Int?,
    val gamesDelta: Int?,
    val snapshotCount: Int
)

@Serializable
data class PlayerPageResponse(val total: Int, val players: List<PlayerRowResponse>)

@Serializable
data class SnapshotPointResponse(
    val date: String,
    val rating: Int,
    val peakRating: Int,
    val wins: Int,
    val games: Int
)

private fun PlayerRow.toResponse() = PlayerRowResponse(
    brawlhallaId, name, lastSnapshotDate?.toString(), rating, peakRating, wins, games,
    ratingDelta, winsDelta, gamesDelta, snapshotCount
)

/** Read-only routes behind the web dashboard. */
fun Route.dashboardRoutes(dashboardService: DashboardService, jobStatus: () -> SnapshotJobStatus) {
    get("/overview") {
        val overview = dashboardService.getOverview()
        val status = jobStatus()
        call.respond(
            OverviewResponse(
                trackedPlayers = overview.trackedPlayers,
                playersWithSnapshot = overview.playersWithSnapshot,
                unrankedPlayers = overview.unrankedPlayers,
                snapshotDays = overview.snapshotDays,
                lastSnapshotDate = overview.lastSnapshotDate?.toString(),
                snapshotsPerDay = overview.snapshotsPerDay.map { DailyCountResponse(it.date.toString(), it.count) },
                ratingDistribution = overview.ratingDistribution.map {
                    RatingBucketResponse(it.from, it.from + RATING_BUCKET_SIZE - 1, it.count)
                },
                snapshotJob = SnapshotJobResponse(status.running, status.processed, status.total)
            )
        )
    }

    get("/players") {
        val params = call.request.queryParameters
        val limit = params["limit"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE
        val offset = params["offset"]?.toIntOrNull() ?: 0
        val result = dashboardService.getPlayers(
            period = params["period"] ?: "7d",
            search = params["q"]?.takeIf { it.isNotBlank() },
            sort = params["sort"],
            order = params["order"],
            limit = limit,
            offset = offset
        )
        when (result) {
            is GetPlayersResult.Success ->
                call.respond(PlayerPageResponse(result.page.total, result.page.players.map { it.toResponse() }))
            is GetPlayersResult.Invalid -> call.respondError(HttpStatusCode.BadRequest, result.reason)
        }
    }

    get("/players/{brawlhallaId}/snapshots") {
        val brawlhallaId = call.brawlhallaIdParameter()
            ?: return@get call.respondError(HttpStatusCode.BadRequest, "Invalid brawlhallaId")
        val snapshots = dashboardService.getSnapshots(brawlhallaId)
            ?: return@get call.respondError(HttpStatusCode.NotFound, "Player not tracked")
        call.respond(snapshots.map {
            SnapshotPointResponse(it.snapshotDate.toString(), it.rating, it.peakRating, it.wins, it.games)
        })
    }
}

private const val DEFAULT_PAGE_SIZE = 50
private const val RATING_BUCKET_SIZE = 100
