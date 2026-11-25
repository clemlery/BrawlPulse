package com.brawlpulse.api.features.player

import com.brawlpulse.api.features.player.exceptions.BrawlhallaApiUnavailableException
import com.brawlpulse.api.features.player.exceptions.PlayerNotFoundException
import com.brawlpulse.api.features.player.exceptions.SteamIdNotLinkedException
import com.brawlpulse.api.features.player.result.AddPlayerResult
import com.brawlpulse.api.features.player.result.DeletePlayerResult
import com.brawlpulse.api.plugins.configureSerialization
import com.brawlpulse.api.plugins.configureStatusPages
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.routing.*
import io.ktor.server.testing.*
import io.mockk.*
import kotlinx.serialization.json.*
import org.junit.Before
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerRoutesTest {

    private val mockPlayerService = mockk<PlayerService>()
    private val testApiKey = "test-api-key"

    private val testPlayer = Player(
        id = 1,
        brawlhallaId = 123456,
        steamId = 76561198123456789L,
        currentName = "TestPlayer",
        addedAt = OffsetDateTime.now()
    )

    private val playerWithoutSteamId = testPlayer.copy(id = 2, brawlhallaId = 654321, steamId = null)

    @Before
    fun setUp() {
        clearMocks(mockPlayerService)
    }

    private fun ApplicationTestBuilder.setupRouting() {
        application {
            configureSerialization()
            configureStatusPages()
            routing {
                playerRoutes(mockPlayerService, testApiKey)
            }
        }
    }

    private suspend fun ApplicationTestBuilder.postPlayers(body: String) =
        client.post("/players") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun HttpResponse.errorField(): String = json()["error"]!!.jsonPrimitive.content

    // --- POST /players with steamId ---------------------------------------------

    @Test
    fun `POST players with steamId returns 201 Created when new player is added`() = testApplication {
        setupRouting()
        coEvery { mockPlayerService.addPlayerBySteamId(testPlayer.steamId!!, testApiKey) } returns AddPlayerResult.Created(testPlayer)

        val response = postPlayers("""{"steamId": ${testPlayer.steamId}}""")

        assertEquals(HttpStatusCode.Created, response.status)
        val body = response.json()
        assertEquals(testPlayer.steamId, body["steamId"]!!.jsonPrimitive.long)
        assertEquals(testPlayer.brawlhallaId, body["brawlhallaId"]!!.jsonPrimitive.int)
        assertEquals(testPlayer.currentName, body["currentName"]!!.jsonPrimitive.content)
    }

    @Test
    fun `POST players with steamId returns 200 OK when player is already tracked`() = testApplication {
        setupRouting()
        coEvery { mockPlayerService.addPlayerBySteamId(testPlayer.steamId!!, testApiKey) } returns AddPlayerResult.AlreadyTracked(testPlayer)

        val response = postPlayers("""{"steamId": ${testPlayer.steamId}}""")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(testPlayer.steamId, response.json()["steamId"]!!.jsonPrimitive.long)
    }

    @Test
    fun `POST players returns 404 when steamId is not linked to Brawlhalla`() = testApplication {
        setupRouting()
        coEvery { mockPlayerService.addPlayerBySteamId(any(), testApiKey) } throws SteamIdNotLinkedException("SteamId 99999999999 not linked")

        val response = postPlayers("""{"steamId": 99999999999}""")

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("Steam ID not linked to a Brawlhalla account", response.errorField())
        assertFalse(response.bodyAsText().contains("99999999999"), "Exception details leaked")
    }

    @Test
    fun `POST players returns 503 when Brawlhalla API is unavailable`() = testApplication {
        setupRouting()
        coEvery { mockPlayerService.addPlayerBySteamId(any(), testApiKey) } throws BrawlhallaApiUnavailableException("Rate limit exceeded")

        val response = postPlayers("""{"steamId": 12345678901}""")

        assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
        assertEquals("Brawlhalla API unavailable", response.errorField())
    }

    // --- POST /players with brawlhallaId ----------------------------------------

    @Test
    fun `POST players with brawlhallaId returns 201 Created without steamId`() = testApplication {
        setupRouting()
        coEvery { mockPlayerService.addPlayerByBrawlhallaId(playerWithoutSteamId.brawlhallaId, testApiKey) } returns
            AddPlayerResult.Created(playerWithoutSteamId)

        val response = postPlayers("""{"brawlhallaId": ${playerWithoutSteamId.brawlhallaId}}""")

        assertEquals(HttpStatusCode.Created, response.status)
        val body = response.json()
        assertEquals(playerWithoutSteamId.brawlhallaId, body["brawlhallaId"]!!.jsonPrimitive.int)
        assertEquals(JsonNull, body["steamId"])
        coVerify(exactly = 0) { mockPlayerService.addPlayerBySteamId(any(), any()) }
    }

    @Test
    fun `POST players with brawlhallaId returns 200 OK when player is already tracked`() = testApplication {
        setupRouting()
        coEvery { mockPlayerService.addPlayerByBrawlhallaId(testPlayer.brawlhallaId, testApiKey) } returns AddPlayerResult.AlreadyTracked(testPlayer)

        val response = postPlayers("""{"brawlhallaId": ${testPlayer.brawlhallaId}}""")

        assertEquals(HttpStatusCode.OK, response.status)
    }

    @Test
    fun `POST players with unknown brawlhallaId returns 404`() = testApplication {
        setupRouting()
        coEvery { mockPlayerService.addPlayerByBrawlhallaId(any(), testApiKey) } throws PlayerNotFoundException("BrawlhallaId 42 not found")

        val response = postPlayers("""{"brawlhallaId": 42}""")

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("Brawlhalla player not found", response.errorField())
    }

    // --- POST /players validation -----------------------------------------------

    @Test
    fun `POST players returns 400 when both identifiers are given`() = testApplication {
        setupRouting()

        val response = postPlayers("""{"brawlhallaId": 123456, "steamId": 76561198123456789}""")

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertEquals("Provide exactly one of brawlhallaId or steamId", response.errorField())
        coVerify(exactly = 0) { mockPlayerService.addPlayerBySteamId(any(), any()) }
        coVerify(exactly = 0) { mockPlayerService.addPlayerByBrawlhallaId(any(), any()) }
    }

    @Test
    fun `POST players returns 400 when no identifier is given`() = testApplication {
        setupRouting()

        val response = postPlayers("{}")

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertEquals("Provide exactly one of brawlhallaId or steamId", response.errorField())
    }

    @Test
    fun `POST players returns 400 when both identifiers are null`() = testApplication {
        setupRouting()

        val response = postPlayers("""{"brawlhallaId": null, "steamId": null}""")

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `POST players returns 400 for a non positive brawlhallaId`() = testApplication {
        setupRouting()

        val response = postPlayers("""{"brawlhallaId": -5}""")

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertEquals("Identifiers must be positive integers", response.errorField())
    }

    // --- DELETE /players/{brawlhallaId} -----------------------------------------

    @Test
    fun `DELETE players by brawlhallaId returns 204 when removed`() = testApplication {
        setupRouting()
        coEvery { mockPlayerService.deletePlayer(123456) } returns DeletePlayerResult.Removed

        val response = client.delete("/players/123456")

        assertEquals(HttpStatusCode.NoContent, response.status)
        coVerify(exactly = 1) { mockPlayerService.deletePlayer(123456) }
    }

    @Test
    fun `DELETE players returns 404 with a JSON error when not tracked`() = testApplication {
        setupRouting()
        coEvery { mockPlayerService.deletePlayer(42) } returns DeletePlayerResult.NotFound(42)

        val response = client.delete("/players/42")

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("Player not tracked", response.errorField())
    }

    @Test
    fun `DELETE players returns 400 for an invalid brawlhallaId`() = testApplication {
        setupRouting()

        for (invalid in listOf("abc", "0", "76561198123456789")) {
            val response = client.delete("/players/$invalid")

            assertEquals(HttpStatusCode.BadRequest, response.status, "for $invalid")
            assertEquals("Invalid brawlhallaId", response.errorField())
            assertTrue(response.contentType()?.match(ContentType.Application.Json) == true)
        }
        coVerify(exactly = 0) { mockPlayerService.deletePlayer(any()) }
    }
}
