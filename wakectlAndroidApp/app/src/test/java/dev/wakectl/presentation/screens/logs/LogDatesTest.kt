package dev.wakectl.presentation.screens.logs

import dev.wakectl.data.local.LogEntry
import dev.wakectl.data.local.Severity
import dev.wakectl.data.local.Source
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class LogDatesTest {
    @Test fun hostLogsMatchBothSelectedIdsAndAllowAnUnassignedController() {
        val global = entry("2026-12-16T12:00:00Z")
        val selected = global.copy(computerId = "pc", controllerId = "esp32")
        val previousController = selected.copy(controllerId = "old-esp32")
        val otherComputer = selected.copy(computerId = "other-pc")
        val events = listOf(global, selected, previousController, otherComputer)

        assertEquals(listOf(selected), events.filter(LogDeviceFilters("pc", "esp32")::matches))
        assertEquals(listOf(selected, previousController), events.filter(LogDeviceFilters(computerId = "pc")::matches))
        assertEquals(events, events.filter(LogDeviceFilters()::matches))
    }

    @Test fun daysAppearInTheNarrowestPeriodWithAccurateCounts() {
        val today = LocalDate.parse("2026-12-16")
        val dates = listOf("2026-12-16", "2026-12-14", "2026-12-14", "2026-12-13",
            "2026-11-30", "2025-12-30")
        val result = logDatesByPeriod(dates.map { entry("${it}T12:00:00Z") }, today, ZoneOffset.UTC)

        assertEquals(listOf("2026-12-16" to 1, "2026-12-14" to 2),
            result.getValue(LogPeriod.WEEK).map { it.key.toString() to it.value })
        assertEquals("2026-12-13", result.getValue(LogPeriod.MONTH).single().key.toString())
        assertEquals("2026-11-30", result.getValue(LogPeriod.YEAR).single().key.toString())
        assertEquals("2025-12-30", result.getValue(LogPeriod.OTHER).single().key.toString())
    }

    @Test fun calendarWeekUsesTheDeviceDateAndCanCrossYears() {
        val today = LocalDate.parse("2027-01-01")
        val zone = ZoneId.of("Europe/Moscow")
        val events = listOf(entry("2026-12-31T22:30:00Z"), entry("2026-12-28T15:00:00Z"),
            entry("2026-12-27T15:00:00Z"))
        val result = logDatesByPeriod(events, today, zone)

        assertEquals(listOf("2027-01-01", "2026-12-28"),
            result.getValue(LogPeriod.WEEK).map { it.key.toString() })
        assertEquals("2026-12-27", result.getValue(LogPeriod.OTHER).single().key.toString())
    }

    private fun entry(timestamp: String) =
        LogEntry(Instant.parse(timestamp).epochSecond, Severity.INFO, Source.APP, "event")
}
