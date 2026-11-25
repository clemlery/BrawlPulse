package com.brawlpulse.api.features.player

import com.brawlpulse.api.features.player.exceptions.BrawlhallaApiUnavailableException
import com.brawlpulse.api.features.player.exceptions.PlayerNotFoundException
import com.brawlpulse.api.features.player.exceptions.SteamIdNotLinkedException
import com.brawlpulse.api.features.player.result.AddPlayerResult
import com.brawlpulse.api.features.player.result.DeletePlayerResult
import com.brawlpulse.api.plugins.respondError
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable

/** Exactly one of the two identifiers must be set. */
@Serializable
data class AddPlayerRequest(
    val brawlhallaId: Int? = null,
    val steamId: Long? = null
)

@Serializable
data class PlayerResponse(
    val brawlhallaId: Int,
    val steamId: Long?,
    val currentName: String
)

private fun Player.toResponse() = PlayerResponse(
    brawlhallaId = brawlhallaId,
    steamId = steamId,
    currentName = currentName
)

/** Parses the {brawlhallaId} path parameter; null when it is not a positive integer. */
internal fun ApplicationCall.brawlhallaIdParameter(): Int? =
    parameters["brawlhallaId"]?.toIntOrNull()?.takeIf { it > 0 }

fun Route.playerRoutes(playerService: PlayerService, bhApiKey: String) {
    post("/players") {
        val request = call.receive<AddPlayerRequest>()
        val brawlhallaId = request.brawlhallaId
        val steamId = request.steamId
        if ((brawlhallaId == null) == (steamId == null)) {
            return@post call.respondError(HttpStatusCode.BadRequest, "Provide exactly one of brawlhallaId or steamId")
        }
        if ((brawlhallaId != null && brawlhallaId <= 0) || (steamId != null && steamId <= 0)) {
            return@post call.respondError(HttpStatusCode.BadRequest, "Identifiers must be positive integers")
        }

        try {
            val result = if (brawlhallaId != null) {
                playerService.addPlayerByBrawlhallaId(brawlhallaId, bhApiKey)
            } else {
                playerService.addPlayerBySteamId(steamId!!, bhApiKey)
            }
            when (result) {
                is AddPlayerResult.Created -> call.respond(HttpStatusCode.Created, result.player.toResponse())
                is AddPlayerResult.AlreadyTracked -> call.respond(HttpStatusCode.OK, result.player.toResponse())
            }
        } catch (e: SteamIdNotLinkedException) {
            call.application.log.info("POST /players: {}", e.message)
            call.respondError(HttpStatusCode.NotFound, "Steam ID not linked to a Brawlhalla account")
        } catch (e: PlayerNotFoundException) {
            call.application.log.info("POST /players: {}", e.message)
            call.respondError(HttpStatusCode.NotFound, "Brawlhalla player not found")
        } catch (e: BrawlhallaApiUnavailableException) {
            call.application.log.warn("POST /players: {}", e.message, e)
            call.respondError(HttpStatusCode.ServiceUnavailable, "Brawlhalla API unavailable")
        }
    }

    delete("/players/{brawlhallaId}") {
        val brawlhallaId = call.brawlhallaIdParameter()
            ?: return@delete call.respondError(HttpStatusCode.BadRequest, "Invalid brawlhallaId")

        when (playerService.deletePlayer(brawlhallaId)) {
            is DeletePlayerResult.Removed -> call.respond(HttpStatusCode.NoContent)
            is DeletePlayerResult.NotFound -> call.respondError(HttpStatusCode.NotFound, "Player not tracked")
        }
    }
}
