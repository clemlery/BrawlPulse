package com.brawlpulse.api.features.snapshot

import kotlinx.serialization.json.JsonElement

/**
 * What one daily snapshot stores, gathered from the v1 API:
 * [wins], [games] and [legendsRaw] from mode=all (every game mode), [rating] and
 * [peakRating] from mode=ranked_1v1 (0 when the player has no ranked 1v1 game
 * this season, as the v0 API reported unranked players).
 */
data class SnapshotStats(
    val brawlhallaId: Int,
    val name: String,
    val wins: Int,
    val games: Int,
    val rating: Int,
    val peakRating: Int,
    val legendsRaw: JsonElement
)
