package com.brawlpulse.api.features.player

import java.time.OffsetDateTime

data class Player(
    val id: Int,
    val brawlhallaId: Int,
    val steamId: Long?,
    val currentName: String,
    val addedAt: OffsetDateTime
)