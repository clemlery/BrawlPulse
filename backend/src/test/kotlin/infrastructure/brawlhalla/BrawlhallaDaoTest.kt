package com.brawlpulse.api.infrastructure.brawlhalla

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BrawlhallaDaoTest {

    private val apiKey = "super-secret-api-key"

    private fun daoRespondingWith(status: HttpStatusCode, body: String) =
        BrawlhallaDao(MockEngine { respond(content = body, status = status) })

    private fun Throwable.fullStackTrace(): String =
        java.io.StringWriter().also { printStackTrace(java.io.PrintWriter(it)) }.toString()

    @Test
    fun `forbidden response does not leak the api key`() = runBlocking {
        val dao = daoRespondingWith(HttpStatusCode.Forbidden, "Invalid api key")

        val exception = assertFailsWith<InvalidApiKeyException> {
            dao.getPlayerGlobalStats(42, apiKey)
        }

        assertFalse(exception.fullStackTrace().contains(apiKey), "API key leaked in stack trace")
        assertTrue(exception.message!!.contains("/player/42/stats"))
        assertTrue(exception.message!!.contains("403"))
    }

    @Test
    fun `not found response does not leak the api key`() = runBlocking {
        val dao = daoRespondingWith(HttpStatusCode.NotFound, "Not Found")

        val exception = assertFailsWith<NotFoundException> {
            dao.searchPlayer(76561198000000000, apiKey)
        }

        assertFalse(exception.fullStackTrace().contains(apiKey), "API key leaked in stack trace")
    }

    @Test
    fun `server errors are retried before failing without leaking the api key`() = runBlocking {
        var calls = 0
        val dao = BrawlhallaDao(MockEngine {
            calls++
            respond(content = "Service Unavailable", status = HttpStatusCode.ServiceUnavailable)
        })

        val exception = assertFailsWith<ServerErrorException> {
            dao.getPlayerRankedStats(42, apiKey)
        }

        assertEquals(4, calls, "Expected 1 call + 3 retries")
        assertFalse(exception.fullStackTrace().contains(apiKey), "API key leaked in stack trace")
    }

    private fun daoRespondingJson(body: String) = BrawlhallaDao(MockEngine {
        respond(
            content = body,
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        )
    })

    @Test
    fun `search with an unknown steam id maps the empty array to NotFoundException`() = runBlocking {
        val dao = daoRespondingJson("[]")

        assertFailsWith<NotFoundException> {
            dao.searchPlayer(76561190000000000, apiKey)
        }
        Unit
    }

    @Test
    fun `search with a linked steam id returns the player`() = runBlocking {
        val dao = daoRespondingJson("""{"brawlhalla_id": 2, "name": "bmgtherealfirstdan"}""")

        val player = dao.searchPlayer(76561198000000000, apiKey)

        assertEquals(2, player.brawlhallaId)
        assertEquals("bmgtherealfirstdan", player.name)
    }

    @Test
    fun `global stats of an unknown brawlhalla id maps the empty object to NotFoundException`() = runBlocking {
        val dao = daoRespondingJson("{}")

        val exception = assertFailsWith<NotFoundException> {
            dao.getPlayerGlobalStats(999999999, apiKey)
        }

        assertFalse(exception.fullStackTrace().contains(apiKey), "API key leaked in stack trace")
    }

    // --- v1 ------------------------------------------------------------------

    private val v1AllBody = """
        {"brawlhalla_id": 5461700, "name": "Lopes", "games": 146231, "wins": 109845, "xp": 15814938,
         "level": 100, "damage_bomb": 55728, "region_ranks": [],
         "legends": [{"legend_id": 10, "games": 7448, "wins": 5641, "damage_dealt": 4002615}]}
    """.trimIndent()

    private val v1RankedBody = """
        {"brawlhalla_id": 5461700, "name": "Lopes", "games": 2712, "wins": 2348, "rating": 2864,
         "peak_rating": 2893, "region": "BRZ", "region_ranks": [],
         "legends": [{"legend_id": 10, "games": 8, "wins": 8, "rating": 1142, "peak_rating": 1142, "tier": "Silver 1"}]}
    """.trimIndent()

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    @Test
    fun `v1 all stats are requested with query parameters and no api key`() = runBlocking {
        val requested = mutableListOf<io.ktor.http.Url>()
        val dao = BrawlhallaDao(MockEngine { request ->
            requested += request.url
            respond(v1AllBody, HttpStatusCode.OK, jsonHeaders)
        })

        val stats = dao.getPlayerStatsAllV1(5461700)

        assertEquals(5461700, stats.brawlhallaId)
        assertEquals("Lopes", stats.name)
        assertEquals(146231, stats.games)
        assertEquals(109845, stats.wins)
        assertEquals(1, stats.legends.jsonArray.size)
        val url = requested.single()
        assertEquals("/v1/player/stats", url.encodedPath)
        assertEquals("5461700", url.parameters["brawlhalla_id"])
        assertEquals("all", url.parameters["mode"])
        assertFalse(url.parameters.contains("api_key"))
    }

    @Test
    fun `v1 ranked 1v1 stats map rating and peak rating`() = runBlocking {
        var mode: String? = null
        val dao = BrawlhallaDao(MockEngine { request ->
            mode = request.url.parameters["mode"]
            respond(v1RankedBody, HttpStatusCode.OK, jsonHeaders)
        })

        val stats = dao.getPlayerStatsRanked1v1V1(5461700)

        assertEquals("ranked_1v1", mode)
        assertEquals(2864, stats.rating)
        assertEquals(2893, stats.peakRating)
        assertEquals(2712, stats.games)
    }

    @Test
    fun `v1 plain text Player not found maps to NotFoundException without the query string`() = runBlocking {
        val dao = daoRespondingWith(HttpStatusCode.NotFound, "Player not found")

        val exception = assertFailsWith<NotFoundException> {
            dao.getPlayerStatsAllV1(999999999)
        }

        assertTrue(exception.message!!.contains("/v1/player/stats"))
        assertFalse(exception.message!!.contains("brawlhalla_id="), "Query string leaked in message")
    }

    @Test
    fun `v1 bad request maps to BadRequestException`() = runBlocking {
        val dao = daoRespondingWith(HttpStatusCode.BadRequest, "mode: invalid")

        assertFailsWith<BadRequestException> {
            dao.getPlayerStatsRanked1v1V1(42)
        }
        Unit
    }

    @Test
    fun `v1 calls acquire the shared rate limiter once per attempt, retries included`() = runBlocking {
        var acquired = 0
        val limiter = RateLimiter(1000, kotlin.time.Duration.parse("5m"), clock = { acquired++; 0L })
        var calls = 0
        val dao = BrawlhallaDao(MockEngine {
            calls++
            if (calls == 1) respond("Service Unavailable", HttpStatusCode.ServiceUnavailable)
            else respond(v1AllBody, HttpStatusCode.OK, jsonHeaders)
        }, v1RateLimiter = limiter)

        dao.getPlayerStatsAllV1(5461700)

        assertEquals(2, calls)
        assertEquals(2, acquired, "Expected one permit per HTTP attempt")
    }

    @Test
    fun `v0 calls do not consume the v1 rate limiter`() = runBlocking {
        var acquired = 0
        val limiter = RateLimiter(1000, kotlin.time.Duration.parse("5m"), clock = { acquired++; 0L })
        val dao = BrawlhallaDao(MockEngine {
            respond("""{"brawlhalla_id": 2, "name": "bmgdan"}""", HttpStatusCode.OK, jsonHeaders)
        }, v1RateLimiter = limiter)

        dao.searchPlayer(76561198000000000, apiKey)

        assertEquals(0, acquired)
    }
}
