package com.brawlpulse.api.features.player.result

sealed class DeletePlayerResult {
    object Removed : DeletePlayerResult()
    data class NotFound(val brawlhallaId: Int) : DeletePlayerResult()
}