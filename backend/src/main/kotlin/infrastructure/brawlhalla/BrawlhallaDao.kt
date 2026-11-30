package com.brawlpulse.api.infrastructure.brawlhalla

import com.brawlpulse.api.infrastructure.brawlhalla.models.PlayerStatsGlobal
import com.brawlpulse.api.infrastructure.brawlhalla.models.PlayerStatsRanked
import com.brawlpulse.api.infrastructure.brawlhalla.models.SearchPlayerResponse
import com.brawlpulse.api.infrastructure.brawlhalla.models.v1.PlayerStatsAllV1
import com.brawlpulse.api.infrastructure.brawlhalla.models.v1.PlayerStatsRanked1v1V1
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.HttpRequest
import io.ktor.client.request.get
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Client for the Brawlhalla API.
 *
 * v0 calls take the API key; the v1 calls (`/v1/...`) need none and are throttled
 * by [v1RateLimiter], acquired once per HTTP attempt (retries included) so a
 * shared limiter really bounds the traffic sent.
 */
class BrawlhallaDao(
    engine: HttpClientEngine = CIO.create(),
    private val v1RateLimiter: RateLimiter? = null
) {

    private val client = HttpClient(engine) {
        // Without this, non-2xx responses skip HttpResponseValidator and fail later in body().
        expectSuccess = true
        install(HttpRequestRetry) {
            maxRetries = 3
            retryIf { request, response ->
                (response.status == HttpStatusCode.TooManyRequests)
            }
            retryOnServerErrors(maxRetries = 3)
            exponentialDelay()
        }
        HttpResponseValidator {
            handleResponseExceptionWithRequest { exception, request ->
                val clientException = exception as? ResponseException ?: return@handleResponseExceptionWithRequest
                val exceptionResponse = clientException.response
                val exceptionResponseText = exceptionResponse.bodyAsText()
                // Ktor's ResponseException embeds the full request URL, api_key query
                // parameter included, in its message. It is deliberately NOT chained as
                // the cause so the key never ends up in logs or stack traces.
                val message = describeFailure(request, exceptionResponse.status, exceptionResponseText)
                when (exceptionResponse.status) {
                    HttpStatusCode.Unauthorized -> throw IllegalStateException(message)
                    HttpStatusCode.Forbidden -> throw InvalidApiKeyException(message)
                    HttpStatusCode.NotFound -> {
                        // v1 answers a plain-text "Player not found" for unknown players.
                        if (request.url.isV1() || exceptionResponseText.startsWith("Not Found")) throw NotFoundException(message)
                        else throw BadRequestException(message)
                    }
                    HttpStatusCode.BadRequest -> throw BadRequestException(message)
                    HttpStatusCode.TooManyRequests -> throw RateLimitExceededException(message)
                    HttpStatusCode.ServiceUnavailable -> throw ServerErrorException(message)
                    else -> throw UncoveredException(message)
                }
            }
        }
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    }.apply {
        // Registered after HttpRequestRetry, so it runs for every attempt.
        plugin(HttpSend).intercept { request ->
            if (v1RateLimiter != null && request.url.encodedPath.startsWith("/v1/")) v1RateLimiter.acquire()
            execute(request)
        }
    }

    private val lenientJson = Json { ignoreUnknownKeys = true }

    suspend fun searchPlayer(
        steamId : Long,
        apiKey : String
    ) : SearchPlayerResponse {
        val response = client.get(Constants.SEARCH_PLAYER_URL) {
            url {
                parameters.append("steamid", steamId.toString())
                parameters.append("api_key", apiKey)
            }
        }

        // For an unknown Steam ID the API answers 200 with an empty array instead of a 404.
        val body = response.body<JsonElement>()
        if (body is JsonArray) {
            throw NotFoundException("No Brawlhalla account linked to Steam ID $steamId")
        }
        return lenientJson.decodeFromJsonElement(SearchPlayerResponse.serializer(), body)
    }

    suspend fun getPlayerGlobalStats(
        brawlhallaId: Int,
        apiKey : String
    ) : PlayerStatsGlobal {
        val response = client.get(Constants.GLOBAL_STATS_URL(brawlhallaId)) {
            url {
                parameters.append("api_key", apiKey)
            }
        }

        // For an unknown Brawlhalla ID the API answers 200 with an empty object instead of a 404.
        val body = response.body<JsonElement>()
        if (body is JsonObject && body.isEmpty()) {
            throw NotFoundException("No Brawlhalla player with ID $brawlhallaId")
        }
        return lenientJson.decodeFromJsonElement(PlayerStatsGlobal.serializer(), body)
    }

    suspend fun getPlayerRankedStats(
        brawlhallaId : Int,
        apiKey : String
    ) : PlayerStatsRanked{
        val response = client.get(Constants.RANKED_STATS_URL(brawlhallaId)) {
            url {
                parameters.append("api_key", apiKey)
            }
        }

        return response.body()
    }

    /** v1, no API key. Throws [NotFoundException] for an unknown Brawlhalla ID. */
    suspend fun getPlayerStatsAllV1(brawlhallaId: Int): PlayerStatsAllV1 =
        getPlayerStatsV1(brawlhallaId, "all").body()

    /**
     * v1, no API key. Throws [NotFoundException] both for an unknown Brawlhalla ID and
     * for a player without ranked 1v1 game this season: call [getPlayerStatsAllV1]
     * first to tell them apart.
     */
    suspend fun getPlayerStatsRanked1v1V1(brawlhallaId: Int): PlayerStatsRanked1v1V1 =
        getPlayerStatsV1(brawlhallaId, "ranked_1v1").body()

    private suspend fun getPlayerStatsV1(brawlhallaId: Int, mode: String) =
        client.get(Constants.V1_PLAYER_STATS_URL) {
            url {
                parameters.append("brawlhalla_id", brawlhallaId.toString())
                parameters.append("mode", mode)
            }
        }

    private fun Url.isV1() = encodedPath.startsWith("/v1/")

    /** Describes a failed call without its query string, which carries the API key. */
    private fun describeFailure(request: HttpRequest, status: HttpStatusCode, body: String): String =
        "Brawlhalla API ${request.method.value} ${request.url.host}${request.url.encodedPath} failed with $status: $body"
}
