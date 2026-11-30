package com.brawlpulse.api.features.stats

import java.time.LocalDate

/** Periods accepted by the stats and dashboard routes. */
val SUPPORTED_PERIODS = listOf("7d", "4w", "6m", "1y", "all")

/** First day included in [period], or null for an unsupported period. */
fun periodStart(period: String, today: LocalDate = LocalDate.now()): LocalDate? = when (period) {
    "7d" -> today.minusDays(7)
    "4w" -> today.minusWeeks(4)
    "6m" -> today.minusMonths(6)
    "1y" -> today.minusYears(1)
    "all" -> LocalDate.of(1970, 1, 1)
    else -> null
}
