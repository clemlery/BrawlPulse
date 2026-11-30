package com.brawlpulse.api.features.player

import com.brawlpulse.api.features.player.exceptions.BrawlhallaApiUnavailableException
import com.brawlpulse.api.features.player.exceptions.PlayerNotFoundException
import com.brawlpulse.api.features.player.exceptions.PlayerServiceException
import com.brawlpulse.api.features.player.exceptions.SteamIdNotLinkedException
import com.brawlpulse.api.features.player.result.AddPlayerResult
import com.brawlpulse.api.features.player.result.DeletePlayerResult
import com.brawlpulse.api.features.snapshot.DailySnapshotsService
import com.brawlpulse.api.infrastructure.brawlhalla.BadRequestException
import com.brawlpulse.api.infrastructure.brawlhalla.BrawlhallaDao
import com.brawlpulse.api.infrastructure.brawlhalla.InvalidApiKeyException
import com.brawlpulse.api.infrastructure.brawlhalla.NotFoundException
import com.brawlpulse.api.infrastructure.brawlhalla.RateLimitExceededException
import com.brawlpulse.api.infrastructure.brawlhalla.ServerErrorException
import com.brawlpulse.api.infrastructure.brawlhalla.UncoveredException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlin.time.Duration.Companion.seconds

open class PlayerService(
    private val bhClient : BrawlhallaDao,
    private val playerRepository: PlayerRepository,
    private val dailySnapshotService: DailySnapshotsService
) {

    /**
     * Tracks the player linked to [steamId], resolved through the v0 search: the
     * only call that still needs the API key.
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
        return track(brawlhallaId, steamId, notLinked)
    }

    /** Tracks a player straight from its Brawlhalla ID (v1 API, no key needed). */
    open suspend fun addPlayerByBrawlhallaId(brawlhallaId : Int) : AddPlayerResult {
        playerRepository.getPlayerByBrawlhallaId(brawlhallaId)?.let { return AddPlayerResult.AlreadyTracked(it) }

        return track(brawlhallaId, null) { e ->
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

    /** Fetches the player's stats (v1), stores the player and its first snapshot. */
    private suspend fun track(
        brawlhallaId: Int,
        steamId: Long?,
        onNotFound: (Throwable) -> PlayerServiceException
    ): AddPlayerResult {
        // Short retries: a client is waiting, and the v1 API sometimes answers a spurious 404.
        val stats = callBrawlhalla(onNotFound) { dailySnapshotService.fetchStats(brawlhallaId, ADD_PLAYER_RETRY_DELAYS) }
        val player = playerRepository.addPlayer(brawlhallaId, stats.name, steamId)
        dailySnapshotService.saveSnapshot(player.id, stats)
        return AddPlayerResult.Created(player)
    }

    private companion object {
        val ADD_PLAYER_RETRY_DELAYS = listOf(1.seconds, 3.seconds)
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
    } catch (e: BadRequestException) {
        throw BrawlhallaApiUnavailableException("Brawlhalla API rejected the request", e)
    }
}
