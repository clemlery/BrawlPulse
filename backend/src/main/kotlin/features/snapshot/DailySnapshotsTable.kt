package com.brawlpulse.api.features.snapshot

import com.brawlpulse.api.features.player.PlayerTable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.jetbrains.exposed.dao.id.IntIdTable
import org.jetbrains.exposed.sql.ReferenceOption
import org.jetbrains.exposed.sql.javatime.CurrentTimestampWithTimeZone
import org.jetbrains.exposed.sql.javatime.date
import org.jetbrains.exposed.sql.javatime.timestampWithTimeZone
import org.jetbrains.exposed.sql.json.jsonb


object DailySnapshotsTable : IntIdTable("daily_snapshots") {
    private val json = Json { ignoreUnknownKeys = true }

    val playerId = integer("player_id")
        .references(PlayerTable.id, onDelete = ReferenceOption.CASCADE)
    val snapshotDate = date("snapshot_date")
    val wins = integer("wins")
    val games = integer("games")
    val rating = integer("rating")
    val peakRating = integer("peak_rating")
    // Raw per-legend stats as returned by the API. Kept untyped: rows written from
    // the v0 API (damagedealt, legend_name_key...) and from v1 (damage_dealt, no
    // legend_name_key) have different shapes.
    val legendsRaw = jsonb<JsonElement>("legends_raw", json)
    val createdAt = timestampWithTimeZone("created_at")
        .defaultExpression(CurrentTimestampWithTimeZone)
}