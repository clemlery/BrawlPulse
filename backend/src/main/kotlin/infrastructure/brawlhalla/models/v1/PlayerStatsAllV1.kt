package com.brawlpulse.api.infrastructure.brawlhalla.models.v1

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * GET /v1/player/stats?mode=all: totals over every game mode.
 * Only the fields BrawlPulse stores are mapped; [legends] is kept raw.
 */
@Serializable
data class PlayerStatsAllV1(
    @SerialName("brawlhalla_id") val brawlhallaId: Int,
    @SerialName("name") val name: String,
    @SerialName("games") val games: Int,
    @SerialName("wins") val wins: Int,
    @SerialName("legends") val legends: JsonElement
)
