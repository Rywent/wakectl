package dev.wakectl.presentation.screens.logs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.wakectl.data.local.LogEntry
import dev.wakectl.data.local.Category
import dev.wakectl.data.local.Severity
import dev.wakectl.data.local.Source
import dev.wakectl.presentation.components.*
import dev.wakectl.ui.theme.Copper
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class LogDeviceFilters(val computerId: String? = null, val controllerId: String? = null) {
    fun matches(event: LogEntry): Boolean =
        (computerId == null || event.computerId == computerId) &&
            (controllerId == null || event.controllerId == controllerId)
}

@Composable
internal fun LogsScreen(
    events: List<LogEntry>,
    logError: String?,
    clear: (() -> Unit)? = null,
    openDates: ((LogDeviceFilters) -> Unit)? = null,
    date: LocalDate? = null,
    back: (() -> Unit)? = null,
    initialFilters: LogDeviceFilters = LogDeviceFilters(),
    computerName: String? = null,
    controllerName: String? = null,
) {
    var severity by rememberSaveable { mutableStateOf("All") }
    var source by rememberSaveable { mutableStateOf("All") }
    var category by rememberSaveable { mutableStateOf("All") }
    var scopeFilter by rememberSaveable { mutableStateOf("All") }
    var computer by rememberSaveable(initialFilters.computerId) { mutableStateOf(initialFilters.computerId ?: "All") }
    var controller by rememberSaveable(initialFilters.controllerId) { mutableStateOf(initialFilters.controllerId ?: "All") }

    var confirm by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf(false) }

    val zone = ZoneId.systemDefault()
    val computers = remember(events, initialFilters.computerId, computerName) {
        events.mapNotNull { event -> event.computerId?.let { it to (event.computerName ?: it) } }.toMap()
            .withSelectedDevice(initialFilters.computerId, computerName)
    }
    val controllers = remember(events, initialFilters.controllerId, controllerName) {
        events.mapNotNull { event -> event.controllerId?.let { it to (event.controllerName ?: it) } }.toMap()
            .withSelectedDevice(initialFilters.controllerId, controllerName)
    }

    val deviceFilter = LogDeviceFilters(computer.takeUnless { it == "All" }, controller.takeUnless { it == "All" })
    val groups = remember(events, zone, severity, source, date, category, scopeFilter, deviceFilter) {
        events.filter {
            val global = it.computerId == null && it.controllerId == null
            (scopeFilter == "All" || (scopeFilter == "Global") == global) &&
                deviceFilter.matches(it) &&
                (category == "All" || category == it.category.name) &&
                (severity == "All" || severity == it.severity.name) && (source == "All" || source == it.source.name) &&
                (date == null || date == it.day(zone))
        }.asReversed().sortedByDescending { it.time }.groupBy { it.day(zone) }
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            val snapshot = groups
            exporting = true

            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("No output stream.")
                        output.bufferedWriter().use { writer ->
                            snapshot.values.forEach { entries ->
                                entries.forEach { event ->
                                    writer.write(event.line())
                                    writer.newLine()
                                }
                            }
                        }
                    }
                    notice = "Log saved."
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notice = "Could not export the log."
                } finally {
                    exporting = false
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(Copper.Screen),
        verticalArrangement = Arrangement.spacedBy(Copper.Gap)) {
        if (back != null) LogHistoryHeader(
            when {
                date != null -> "Logs for ${historyDate.format(date)}"
                computerName != null -> "Logs for $computerName"
                else -> "Logs"
            }, back)

        BorderedPanel("FILTER") {
            Row(Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                Filter("Scope", scopeFilter, listOf("Global", "Devices").associateWith { it }) {
                    scopeFilter = it
                    if (it == "Global") { computer = "All"; controller = "All" }
                }
                Filter("Computer", computer, computers, distinguishIds = true) { computer = it; if (it != "All") scopeFilter = "Devices" }
                Filter("Controller", controller, controllers, distinguishIds = true) { controller = it; if (it != "All") scopeFilter = "Devices" }
                Filter("Category", category, Category.entries.associate { it.name to it.name }) { category = it }
                Filter("Level", severity, Severity.entries.associate { it.name to it.name }) { severity = it }
                Filter("Source", source, Source.entries.associate { it.name to it.name }) { source = it }
            }

            if (openDates != null) ActionButton("Date", { openDates(deviceFilter) }, Modifier.fillMaxWidth())

            Row(horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                ActionButton("COPY", {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("Wakectl log",
                            groups.values.flatten().joinToString("\n") { it.line() }))
                }, Modifier.weight(1f), groups.isNotEmpty())
                ActionButton(if (exporting) "SAVING…" else "EXPORT", {
                    val filenameDate = date ?: LocalDate.now(zone)
                    export.launch("wakectl-log-$filenameDate.txt")
                }, Modifier.weight(1f), groups.isNotEmpty() && !exporting)
                if (clear != null) ActionButton("CLEAR", { confirm = true }, Modifier.weight(1f), events.isNotEmpty())
            }

            logError?.let { Text(it, color = Copper.Error, style = MaterialTheme.typography.bodySmall) }
            notice?.let { Text(it, color = Copper.Info, style = MaterialTheme.typography.bodySmall) }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
            if (groups.isEmpty()) item {
                Text("No matching events", color = Copper.Muted, style = MaterialTheme.typography.bodySmall)
            }

            for ((day, entries) in groups) {
                if (date == null) item(key = day.toString()) {
                    Text(day.toString(), color = Copper.Accent, style = MaterialTheme.typography.titleSmall)
                    SectionDivider()
                }

                val byScope = entries.groupBy { it.computerId == null && it.controllerId == null }

                for ((global, scopedEntries) in byScope.entries.sortedByDescending { it.key }) {
                    item(key = "$day/$global") {
                        Text(if (global) "GLOBAL EVENTS" else "DEVICE EVENTS", color = Copper.Muted,
                            style = MaterialTheme.typography.labelSmall)
                    }
                    items(scopedEntries) {
                        EventLogRow(it)
                        Spacer(Modifier.height(Copper.RowGap))
                        SectionDivider()
                    }
                }
            }
        }
    }

    if (confirm && clear != null) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Clear all saved events?") },
        confirmButton = { TextButton(onClick = { clear(); confirm = false }) { Text("Clear", color = Copper.Error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        shape = Copper.Shape,
    )
}

private fun Map<String, String>.withSelectedDevice(id: String?, name: String?): Map<String, String> =
    if (id == null) this else this + (id to (name ?: this[id] ?: id))

@Composable
private fun Filter(label: String, value: String, options: Map<String, String>,
    distinguishIds: Boolean = false, select: (String) -> Unit) {
    var opened by remember { mutableStateOf(false) }

    Box {
        ActionButton("$label · ${options[value] ?: value}", { opened = true })
        CopperDropdownMenu(
            expanded = opened, onDismissRequest = { opened = false },
            modifier = Modifier.heightIn(max = Copper.Touch * 8),
        ) {
            (mapOf("All" to "All") + options).forEach { (id, name) ->
                val caption = if (distinguishIds && id != "All") "$name · ${id.take(8)}" else name
                DropdownMenuItem(text = { Text(caption, style = MaterialTheme.typography.bodySmall) },
                    onClick = { select(id); opened = false })
            }
        }
    }
}
