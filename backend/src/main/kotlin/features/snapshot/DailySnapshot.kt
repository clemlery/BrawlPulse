package com.brawlpulse.api.features.snapshot

import kotlinx.serialization.json.JsonElement
import java.time.LocalDate
import java.time.OffsetDateTime

data class DailySnapshot(
    val id : Int,
    val playerId : Int,
    val snapshotDate : LocalDate,
    val wins : Int,
    val games : Int,
    val rating : Int,
    val peakRating : Int,
    val legendsRaw : JsonElement,
    val createdAt : OffsetDateTime
)
