package com.brawlpulse.api.features.player

interface PlayerRepository {

    suspend fun addPlayer(
        brawlhallaId: Int,
        name: String,
        steamId: Long? = null
    ) : Player

    suspend fun deletePlayer(brawlhallaId : Int) : Boolean

    suspend fun getPlayerByBrawlhallaId(brawlhallaId : Int) : Player?

    suspend fun getPlayerBySteamId(steamId : Long) : Player?

    suspend fun getAllPlayers() : List<Player>

    suspend fun updatePlayerName(id : Int, newName : String): Player?

    /** Records the Steam ID of a player first tracked by Brawlhalla ID. */
    suspend fun linkSteamId(id : Int, steamId : Long): Player?

}
