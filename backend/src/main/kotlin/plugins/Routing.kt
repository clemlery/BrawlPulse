package com.brawlpulse.api.plugins

import com.brawlpulse.api.features.dashboard.DashboardRepositoryImpl
import com.brawlpulse.api.features.dashboard.DashboardService
import com.brawlpulse.api.features.dashboard.dashboardRoutes
import com.brawlpulse.api.features.player.PlayerRepositoryImpl
import com.brawlpulse.api.features.player.PlayerService
import com.brawlpulse.api.features.player.playerRoutes
import com.brawlpulse.api.features.snapshot.DailySnapshotJob
import com.brawlpulse.api.features.snapshot.DailySnapshotsRepositoryImpl
import com.brawlpulse.api.features.snapshot.DailySnapshotsService
import com.brawlpulse.api.features.stats.PlayerStatsService
import com.brawlpulse.api.features.stats.statsRoutes
import com.brawlpulse.api.infrastructure.brawlhalla.BrawlhallaDao
import com.brawlpulse.api.infrastructure.brawlhalla.RateLimiter
import kotlin.time.Duration.Companion.minutes
import java.time.LocalDate
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.authenticate
import io.ktor.server.http.content.staticResources
import io.ktor.server.resources.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun Application.configureRouting() {
    val bhApiKey = System.getProperty("BH_API_KEY") ?: error("BH_API_KEY not configured")

    // One limiter for every v1 call (job and POST /players): the official quota is
    // 2 000 requests / 5 min, 1 500 leaves room for retries and other clients.
    val v1RateLimiter = RateLimiter(maxRequests = 1500, window = 5.minutes)
    val bhClient = BrawlhallaDao(v1RateLimiter = v1RateLimiter)
    val playerRepository = PlayerRepositoryImpl()
    val snapshotRepository = DailySnapshotsRepositoryImpl()
    val dailySnapshotService = DailySnapshotsService(snapshotRepository, bhClient)
    val playerService = PlayerService(bhClient, playerRepository, dailySnapshotService)
    val playerStatsService = PlayerStatsService(playerRepository, snapshotRepository)

    val snapshotJob = DailySnapshotJob(playerRepository, dailySnapshotService)
    val dashboardService = DashboardService(DashboardRepositoryImpl(), playerRepository, snapshotRepository)

    // Isolated scope: a crash in the job does not propagate to the Ktor server
    val schedulerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    schedulerScope.launch { snapshotJob.scheduleDaily() }

    environment.monitor.subscribe(ApplicationStopped) { schedulerScope.cancel() }

    install(Resources)
    configureStatusPages()

    routing {
        get("/health") {
            try {
                dbPing()
                call.respond(HttpStatusCode.OK, buildJsonObject {
                    put("status", "ok")
                    put("db", "connected")
                })
            } catch (e: Exception) {
                call.respond(HttpStatusCode.ServiceUnavailable, buildJsonObject {
                    put("status", "error")
                    put("db", "unreachable")
                })
            }
        }

        authenticate("admin-auth") {
            route("/admin") {
                // ?resumeSince=YYYY-MM-DD only snapshots players without a snapshot
                // since that date, to finish an interrupted run.
                post("/snapshot/run") {
                    val resumeSince = call.request.queryParameters["resumeSince"]?.let {
                        runCatching { LocalDate.parse(it) }.getOrNull()
                            ?: return@post call.respondError(HttpStatusCode.BadRequest, "resumeSince must be a YYYY-MM-DD date")
                    }
                    schedulerScope.launch { snapshotJob.runDailySnapshot(resumeSince) }
                    call.respond(HttpStatusCode.Accepted, "Snapshot job triggered")
                }
            }
        }

        playerRoutes(playerService, bhApiKey)
        statsRoutes(playerStatsService)
        dashboardRoutes(dashboardService, snapshotJob::status)

        // One-page web dashboard (src/main/resources/static/index.html).
        staticResources("/", "static")
    }
}
