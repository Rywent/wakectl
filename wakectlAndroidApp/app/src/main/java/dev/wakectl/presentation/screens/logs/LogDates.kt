package dev.wakectl.presentation.screens.logs

import dev.wakectl.data.local.LogEntry
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

internal enum class LogPeriod(val heading: String) {
    WEEK("This week"),
    MONTH("This month"),
    YEAR("This year"),
    OTHER("Other dates"),
}

internal fun LogEntry.day(zone: ZoneId): LocalDate = Instant.ofEpochSecond(time).atZone(zone).toLocalDate()

internal fun logDatesByPeriod(events: List<LogEntry>, today: LocalDate, zone: ZoneId):
    Map<LogPeriod, List<Map.Entry<LocalDate, Int>>> {
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val nextMonday = monday.plusWeeks(1)
    val month = YearMonth.from(today)

    return events.groupingBy { it.day(zone) }.eachCount().entries
        .sortedByDescending { it.key }
        .groupBy { (date, _) ->
            when {
                date >= monday && date < nextMonday -> LogPeriod.WEEK
                YearMonth.from(date) == month -> LogPeriod.MONTH
                date.year == today.year -> LogPeriod.YEAR
                else -> LogPeriod.OTHER
            }
        }
}
