package com.brawlpulse.api.infrastructure.brawlhalla.models.v1

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** GET /v1/player/stats?mode=ranked_1v1: current ranked 1v1 season. */
@Serializable
data class PlayerStatsRanked1v1V1(
    @SerialName("brawlhalla_id") val brawlhallaId: Int,
    @SerialName("name") val name: String,
    @SerialName("games") val games: Int,
    @SerialName("wins") val wins: Int,
    @SerialName("rating") val rating: Int,
    @SerialName("peak_rating") val peakRating: Int
)
