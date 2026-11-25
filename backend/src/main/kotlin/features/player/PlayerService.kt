package com.brawlpulse.api.features.player

import com.brawlpulse.api.features.player.exceptions.BrawlhallaApiUnavailableException
import com.brawlpulse.api.features.player.exceptions.PlayerNotFoundException
import com.brawlpulse.api.features.player.exceptions.PlayerServiceException
import com.brawlpulse.api.features.player.exceptions.SteamIdNotLinkedException
import com.brawlpulse.api.features.player.result.AddPlayerResult
import com.brawlpulse.api.features.player.result.DeletePlayerResult
import com.brawlpulse.api.features.snapshot.DailySnapshotsService
import com.brawlpulse.api.infrastructure.brawlhalla.BrawlhallaDao
import com.brawlpulse.api.infrastructure.brawlhalla.InvalidApiKeyException
import com.brawlpulse.api.infrastructure.brawlhalla.NotFoundException
import com.brawlpulse.api.infrastructure.brawlhalla.RateLimitExceededException
import com.brawlpulse.api.infrastructure.brawlhalla.ServerErrorException
import com.brawlpulse.api.infrastructure.brawlhalla.UncoveredException
import io.ktor.client.plugins.HttpRequestTimeoutException

open class PlayerService(
    private val bhClient : BrawlhallaDao,
    private val playerRepository: PlayerRepository,
    private val dailySnapshotService: DailySnapshotsService
) {

    /**
     * Tracks the player linked to [steamId], resolved through the v0 search.
     * A player already tracked by Brawlhalla ID gets the Steam ID recorded.
     */
    open suspend fun addPlayerBySteamId(steamId : Long, apiKey: String) : AddPlayerResult {
        playerRepository.getPlayerBySteamId(steamId)?.let { return AddPlayerResult.AlreadyTracked(it) }

        val notLinked = { e: Throwable ->
            SteamIdNotLinkedException("SteamId : $steamId is not in brawlhalla's databases", e)
        }
        val brawlhallaId = callBrawlhalla(notLinked) { bhClient.searchPlayer(steamId, apiKey) }.brawlhallaId

        playerRepository.getPlayerByBrawlhallaId(brawlhallaId)?.let { existing ->
            val linked = playerRepository.linkSteamId(existing.id, steamId) ?: existing
            return AddPlayerResult.AlreadyTracked(linked)
        }
        return track(brawlhallaId, steamId, apiKey, notLinked)
    }

    open suspend fun addPlayerByBrawlhallaId(brawlhallaId : Int, apiKey: String) : AddPlayerResult {
        playerRepository.getPlayerByBrawlhallaId(brawlhallaId)?.let { return AddPlayerResult.AlreadyTracked(it) }

        return track(brawlhallaId, null, apiKey) { e ->
            PlayerNotFoundException("BrawlhallaId : $brawlhallaId is not in brawlhalla's databases", e)
        }
    }

    open suspend fun deletePlayer(brawlhallaId : Int) : DeletePlayerResult {
        val isRemoved = playerRepository.deletePlayer(brawlhallaId)
        return if (isRemoved) {
            DeletePlayerResult.Removed
        } else {
            DeletePlayerResult.NotFound(brawlhallaId)
        }
    }

    /** Fetches the player's stats, stores the player and its first snapshot. */
    private suspend fun track(
        brawlhallaId: Int,
        steamId: Long?,
        apiKey: String,
        onNotFound: (Throwable) -> PlayerServiceException
    ): AddPlayerResult {
        val (playerStatsGlobal, playerStatsRanked) = callBrawlhalla(onNotFound) {
            bhClient.getPlayerGlobalStats(brawlhallaId, apiKey) to bhClient.getPlayerRankedStats(brawlhallaId, apiKey)
        }
        val player = playerRepository.addPlayer(brawlhallaId, playerStatsGlobal.name, steamId)
        dailySnapshotService.addDailySnapshot(player.id, playerStatsGlobal, playerStatsRanked)
        return AddPlayerResult.Created(player)
    }

    /** Translates Brawlhalla client failures into service exceptions. */
    private suspend fun <T> callBrawlhalla(
        onNotFound: (Throwable) -> PlayerServiceException,
        block: suspend () -> T
    ): T = try {
        block()
    } catch (e: NotFoundException) {
        throw onNotFound(e)
    } catch (e: RateLimitExceededException) {
        throw BrawlhallaApiUnavailableException("Rate limit exceeded", e)
    } catch (e: ServerErrorException) {
        throw BrawlhallaApiUnavailableException("Brawlhalla API server error", e)
    } catch (e: InvalidApiKeyException) {
        throw BrawlhallaApiUnavailableException("Invalid API key configuration", e)
    } catch (e: HttpRequestTimeoutException) {
        throw BrawlhallaApiUnavailableException("Brawlhalla API timeout", e)
    } catch (e: UncoveredException) {
        throw BrawlhallaApiUnavailableException("Unexpected Brawlhalla API error", e)
    }
}
