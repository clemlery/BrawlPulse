package com.brawlpulse.api.features.player

import java.time.LocalDate

interface PlayerRepository {

    suspend fun addPlayer(
        brawlhallaId: Int,
        name: String,
        steamId: Long? = null
    ) : Player

    suspend fun deletePlayer(brawlhallaId : Int) : Boolean

    suspend fun getPlayerByBrawlhallaId(brawlhallaId : Int) : Player?

    suspend fun getPlayerBySteamId(steamId : Long) : Player?

    /** Every tracked player, ordered by id. */
    suspend fun getAllPlayers() : List<Player>

    /** Players without any snapshot dated [date] or later, ordered by id (job resume). */
    suspend fun getPlayersWithoutSnapshotSince(date : LocalDate) : List<Player>

    suspend fun updatePlayerName(id : Int, newName : String): Player?

    /** Records the Steam ID of a player first tracked by Brawlhalla ID. */
    suspend fun linkSteamId(id : Int, steamId : Long): Player?

}
