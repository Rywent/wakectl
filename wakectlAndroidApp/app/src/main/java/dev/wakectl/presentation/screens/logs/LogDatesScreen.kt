package dev.wakectl.presentation.screens.logs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import dev.wakectl.data.local.LogEntry
import dev.wakectl.presentation.components.ActionButton
import dev.wakectl.presentation.components.SectionDivider
import dev.wakectl.ui.theme.Copper
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal val historyDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)

@Composable
internal fun LogDatesScreen(events: List<LogEntry>, back: () -> Unit, openDay: (LocalDate) -> Unit) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val periods = remember(events, today, zone) { logDatesByPeriod(events, today, zone) }

    Column(
        Modifier.fillMaxSize().padding(Copper.Screen),
        verticalArrangement = Arrangement.spacedBy(Copper.Gap),
    ) {
        LogHistoryHeader("Log history", back)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (periods.isEmpty()) item {
                Text("No saved logs", color = Copper.Muted)
            }

            for (period in LogPeriod.entries) {
                val days = periods[period] ?: continue
                item(key = period.name) {
                    Text(period.heading, Modifier.padding(vertical = Copper.RowGap),
                        color = Copper.Accent, style = MaterialTheme.typography.titleSmall)
                    SectionDivider()
                }
                items(days, key = { (date, _) -> date.toString() }) { (date, count) ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Copper.Touch)
                            .clickable(role = Role.Button) { openDay(date) }
                            .padding(horizontal = Copper.RowGap),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Copper.RowGap),
                    ) {
                        Text(historyDate.format(date), Modifier.weight(1f),
                            color = Copper.Text, style = MaterialTheme.typography.bodyMedium)
                        Text(if (count == 1) "1 event" else "$count events",
                            color = Copper.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    SectionDivider()
                }
            }
        }
    }
}

@Composable
internal fun LogHistoryHeader(title: String, back: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Copper.Gap),
        verticalAlignment = Alignment.CenterVertically) {
        ActionButton("Back", back, Modifier.widthIn(min = Copper.Touch))
        Text(title, Modifier.weight(1f), color = Copper.Text, style = MaterialTheme.typography.titleMedium)
    }
}
