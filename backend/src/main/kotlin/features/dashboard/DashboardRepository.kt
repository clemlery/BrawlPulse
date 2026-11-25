package com.brawlpulse.api.features.dashboard

interface DashboardRepository {

    suspend fun getOverview(snapshotDaysShown: Int): Overview

    suspend fun getPlayers(query: PlayerQuery): PlayerPage
}
