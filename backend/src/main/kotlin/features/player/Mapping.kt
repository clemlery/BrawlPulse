package com.brawlpulse.api.features.player

fun daoToModel(dao: PlayerDAO) = Player(
    dao.id.value,
    dao.brawlhallaId,
    dao.steamId,
    dao.currentName,
    dao.addedAt
)