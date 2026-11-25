package com.brawlpulse.api.features.dashboard

import com.brawlpulse.api.features.player.Player
import com.brawlpulse.api.features.player.PlayerRepository
import com.brawlpulse.api.features.snapshot.DailySnapshot
import com.brawlpulse.api.features.snapshot.DailySnapshotsRepository
import com.brawlpulse.api.features.snapshot.SnapshotJobStatus
import com.brawlpulse.api.plugins.configureSerialization
import com.brawlpulse.api.plugins.configureStatusPages
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.routing.*
import io.ktor.server.testing.*
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DashboardRoutesTest {

    private val dashboardRepository = mockk<DashboardRepository>()
    private val playerRepository = mockk<PlayerRepository>()
    private val snapshotsRepository = mockk<DailySnapshotsRepository>()
    private val service = DashboardService(dashboardRepository, playerRepository, snapshotsRepository)
    private val jobStatus = SnapshotJobStatus(running = true, processed = 1200, total = 10000)

    private fun ApplicationTestBuilder.setup() {
        application {
            configureSerialization()
            configureStatusPages()
            routing { dashboardRoutes(service) { jobStatus } }
        }
    }

    private suspend fun HttpResponse.json() = Json.parseToJsonElement(bodyAsText()).jsonObject

    private val row = PlayerRow(
        brawlhallaId = 5461700, name = "Lopes", lastSnapshotDate = LocalDate.of(2026, 11, 25),
        rating = 2864, peakRating = 2893, wins = 109845, games = 146231,
        ratingDelta = null, winsDelta = null, gamesDelta = null, snapshotCount = 1
    )

    @Test
    fun `overview exposes counts, charts and the job progress`() = testApplication {
        setup()
        coEvery { dashboardRepository.getOverview(90) } returns Overview(
            trackedPlayers = 10000, playersWithSnapshot = 1200, unrankedPlayers = 3, snapshotDays = 1,
            lastSnapshotDate = LocalDate.of(2026, 11, 25),
            snapshotsPerDay = listOf(DailyCount(LocalDate.of(2026, 11, 25), 1200)),
            ratingDistribution = listOf(RatingBucket(2000, 800), RatingBucket(2100, 400))
        )

        val response = client.get("/overview")

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.json()
        assertEquals(10000, body["trackedPlayers"]!!.jsonPrimitive.int)
        assertEquals("2026-11-25", body["lastSnapshotDate"]!!.jsonPrimitive.content)
        val bucket = body["ratingDistribution"]!!.jsonArray[0].jsonObject
        assertEquals(2000, bucket["from"]!!.jsonPrimitive.int)
        assertEquals(2099, bucket["to"]!!.jsonPrimitive.int)
        val job = body["snapshotJob"]!!.jsonObject
        assertEquals(true, job["running"]!!.jsonPrimitive.boolean)
        assertEquals(1200, job["processed"]!!.jsonPrimitive.int)
    }

    @Test
    fun `players defaults to 7d sorted by rating descending`() = testApplication {
        setup()
        val query = slot<PlayerQuery>()
        coEvery { dashboardRepository.getPlayers(capture(query)) } returns PlayerPage(1, listOf(row))

        val response = client.get("/players")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(PlayerSort.RATING, query.captured.sort)
        assertTrue(query.captured.descending)
        assertEquals(LocalDate.now().minusDays(7), query.captured.since)
        assertEquals(50, query.captured.limit)
        val body = response.json()
        assertEquals(1, body["total"]!!.jsonPrimitive.int)
        val player = body["players"]!!.jsonArray[0].jsonObject
        assertEquals("Lopes", player["name"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, player["ratingDelta"])
    }

    @Test
    fun `players passes search, sort, order and paging through`() = testApplication {
        setup()
        val query = slot<PlayerQuery>()
        coEvery { dashboardRepository.getPlayers(capture(query)) } returns PlayerPage(0, emptyList())

        client.get("/players?period=all&q=lop&sort=name&order=asc&limit=20&offset=40")

        assertEquals("lop", query.captured.search)
        assertEquals(PlayerSort.NAME, query.captured.sort)
        assertEquals(false, query.captured.descending)
        assertEquals(20, query.captured.limit)
        assertEquals(40, query.captured.offset)
    }

    @Test
    fun `players rejects invalid parameters with a JSON error`() = testApplication {
        setup()

        for (params in listOf("period=3d", "sort=elo", "order=up", "limit=0", "limit=1000", "offset=-1")) {
            val response = client.get("/players?$params")

            assertEquals(HttpStatusCode.BadRequest, response.status, "for $params")
            assertTrue(response.json()["error"]!!.jsonPrimitive.content.isNotBlank())
        }
        coVerify(exactly = 0) { dashboardRepository.getPlayers(any()) }
    }

    @Test
    fun `player snapshots are listed oldest first`() = testApplication {
        setup()
        val player = Player(7, 5461700, null, "Lopes", OffsetDateTime.now())
        coEvery { playerRepository.getPlayerByBrawlhallaId(5461700) } returns player
        coEvery { snapshotsRepository.getAllSnapshots(7) } returns listOf(
            DailySnapshot(1, 7, LocalDate.of(2026, 11, 25), 10, 20, 2864, 2893, JsonArray(emptyList()), OffsetDateTime.now())
        )

        val response = client.get("/players/5461700/snapshots")

        assertEquals(HttpStatusCode.OK, response.status)
        val point = Json.parseToJsonElement(response.bodyAsText()).jsonArray.single().jsonObject
        assertEquals("2026-11-25", point["date"]!!.jsonPrimitive.content)
        assertEquals(2864, point["rating"]!!.jsonPrimitive.int)
    }

    @Test
    fun `snapshots of an untracked player return 404`() = testApplication {
        setup()
        coEvery { playerRepository.getPlayerByBrawlhallaId(42) } returns null

        val response = client.get("/players/42/snapshots")

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("Player not tracked", response.json()["error"]!!.jsonPrimitive.content)
    }
}
