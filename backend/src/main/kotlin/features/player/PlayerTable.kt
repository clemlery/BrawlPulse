package com.brawlpulse.api.features.player

import org.jetbrains.exposed.dao.id.IntIdTable
import org.jetbrains.exposed.sql.javatime.CurrentTimestampWithTimeZone
import org.jetbrains.exposed.sql.javatime.timestampWithTimeZone


object PlayerTable : IntIdTable("tracked_players") {
    // Main business identifier.
    val brawlhallaId = integer("brawlhalla_id").uniqueIndex()
    // Only known when the player was added by Steam ID.
    val steamId = long("steam_id").nullable().uniqueIndex()
    val currentName = text("current_name")
    val addedAt = timestampWithTimeZone("added_at")
        .defaultExpression(CurrentTimestampWithTimeZone)
}