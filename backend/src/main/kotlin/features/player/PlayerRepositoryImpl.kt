package com.brawlpulse.api.features.player

import com.brawlpulse.api.plugins.dbQuery
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import java.time.OffsetDateTime

class PlayerRepositoryImpl : PlayerRepository {

    override suspend fun addPlayer(
        brawlhallaId: Int,
        name: String,
        steamId: Long?
    ): Player = dbQuery {
        daoToModel(PlayerDAO.new {
            this.brawlhallaId = brawlhallaId
            this.steamId = steamId
            currentName = name
            addedAt = OffsetDateTime.now()
        })
    }

    override suspend fun deletePlayer(brawlhallaId: Int): Boolean = dbQuery {
        val rowDeleted = PlayerTable.deleteWhere {
            PlayerTable.brawlhallaId eq brawlhallaId
        }
        rowDeleted == 1
    }

    override suspend fun getPlayerByBrawlhallaId(brawlhallaId: Int): Player? = dbQuery {
        PlayerDAO
            .find { PlayerTable.brawlhallaId eq brawlhallaId }
            .limit(1)
            .map(::daoToModel)
            .firstOrNull()
    }

    override suspend fun getPlayerBySteamId(steamId: Long): Player? = dbQuery {
        PlayerDAO
            .find { PlayerTable.steamId eq steamId }
            .limit(1)
            .map(::daoToModel)
            .firstOrNull()
    }

    override suspend fun getAllPlayers(): List<Player> = dbQuery {
        PlayerDAO.all().map(::daoToModel)
    }

    override suspend fun updatePlayerName(id :Int, newName: String): Player? = dbQuery {
        val playerDao = PlayerDAO.findById(id) ?: return@dbQuery null
        playerDao.currentName = newName
        daoToModel(playerDao)
    }

    override suspend fun linkSteamId(id: Int, steamId: Long): Player? = dbQuery {
        val playerDao = PlayerDAO.findById(id) ?: return@dbQuery null
        playerDao.steamId = steamId
        daoToModel(playerDao)
    }

}
