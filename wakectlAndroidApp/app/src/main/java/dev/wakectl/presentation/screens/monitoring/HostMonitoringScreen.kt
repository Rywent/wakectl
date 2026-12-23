package dev.wakectl.presentation.screens.monitoring

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.wakectl.data.remote.Computer
import dev.wakectl.data.remote.HostAgent
import dev.wakectl.presentation.components.ActionButton
import dev.wakectl.presentation.components.BorderedPanel
import dev.wakectl.presentation.components.KeyValue
import dev.wakectl.presentation.components.SectionDivider
import dev.wakectl.presentation.components.StatusIndicator
import dev.wakectl.presentation.screens.settings.SettingsGlyph
import dev.wakectl.presentation.screens.settings.SettingsIcon
import dev.wakectl.ui.theme.Copper
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONException
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.net.ssl.SSLException

internal const val MonitoringIntervalMs = 5_000L
internal const val MonitoringWindowMs = 120_000L

internal data class MonitoringSample(val time: Long, val values: Map<String, Double>)

@Composable
internal fun HostMonitoringScreen(
    computer: Computer?, catalogLoading: Boolean, back: () -> Unit, edit: (Computer) -> Unit,
) {
    val address = computer?.agentAddress.orEmpty().trim()
    val addressError = remember(address) { HostAgent.addressError(address) }
    val configured = address.isNotBlank() && addressError == null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var paused by rememberSaveable(computer?.id, address) { mutableStateOf(false) }
    var expandedSections by rememberSaveable(computer?.id, address) { mutableStateOf(arrayListOf("CPU", "MEMORY")) }
    var expandedInterfaces by rememberSaveable(computer?.id, address) { mutableStateOf<ArrayList<String>?>(null) }
    var processorsExpanded by rememberSaveable(computer?.id, address) { mutableStateOf(false) }
    var latest by remember(computer?.id, address) { mutableStateOf<MonitoringSnapshot?>(null) }
    var samples by remember(computer?.id, address) { mutableStateOf(emptyList<MonitoringSample>()) }
    var failure by remember(computer?.id, address) { mutableStateOf<String?>(null) }

    LaunchedEffect(lifecycle, computer?.id, address, paused) {
        if (!configured || paused) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val started = SystemClock.elapsedRealtime()
                val snapshot = try {
                    decodeMonitoring(HostAgent.readMonitoring(address))
                } catch (_: SocketTimeoutException) {
                    failure = "HostAgent timed out."
                    null
                } catch (_: SSLException) {
                    failure = "The secure connection to HostAgent failed."
                    null
                } catch (e: HostAgent.ResponseException) {
                    failure = if (e.status == 404) "This HostAgent does not expose monitoring. Update the agent."
                        else e.message ?: "HostAgent could not return metrics."
                    null
                } catch (_: IOException) {
                    failure = "Could not reach HostAgent. Check your LAN or NetBird connection."
                    null
                } catch (_: JSONException) {
                    failure = "HostAgent returned invalid monitoring data."
                    null
                }
                currentCoroutineContext().ensureActive()

                if (snapshot != null) {
                    latest = snapshot
                    failure = null
                    if (expandedInterfaces == null) {
                        val interfaces = snapshot.sections.firstOrNull { it.title == NetworkSectionTitle }
                            ?.blocks.orEmpty().mapNotNull { it.title }
                        if (interfaces.isNotEmpty()) expandedInterfaces = ArrayList(interfaces.take(2))
                    }
                }
                val time = SystemClock.elapsedRealtime()
                val values = snapshot?.sections.orEmpty().flatMap { it.blocks }
                    .flatMap { it.chart?.series.orEmpty() }
                    .mapNotNull { series -> series.value?.let { series.id to it } }.toMap()
                samples = samples.dropWhile { time - it.time > MonitoringWindowMs } + MonitoringSample(time, values)
                delay((MonitoringIntervalMs - (time - started)).coerceAtLeast(1_000L))
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = Copper.Screen),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(Copper.Touch)
                .clickable(onClickLabel = "Back to computer", role = Role.Button, onClick = back),
                contentAlignment = Alignment.Center) {
                SettingsGlyph(SettingsIcon.BACK, tint = Copper.Accent)
            }
            Text("wakectl/monitoring", color = Copper.Accent, style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() })
        }
        SectionDivider()

        val snapshot = latest
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Copper.Screen),
            verticalArrangement = Arrangement.spacedBy(Copper.Gap)) {
            item("monitoring") {
                BorderedPanel("MONITORING") {
                    if (computer == null) {
                        Text(if (catalogLoading) "Loading computer…" else "Computer no longer exists.", color = Copper.Muted)
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                            Text(computer.name, Modifier.weight(1f), color = Copper.Text,
                                style = MaterialTheme.typography.titleLarge)
                            when {
                                !configured -> Unit
                                paused -> StatusIndicator("PAUSED", Copper.Muted)
                                failure != null -> StatusIndicator(if (snapshot != null) "STALE" else "UNAVAILABLE", Copper.Warning)
                                snapshot != null -> StatusIndicator("LIVE", Copper.Success)
                                else -> StatusIndicator("CONNECTING", Copper.Info)
                            }
                        }
                        if (configured) {
                            snapshot?.let { KeyValue("Last sample", monitorTimeFormat.format(it.timestamp)) }
                            failure?.let { Text(it, color = Copper.Warning, style = MaterialTheme.typography.bodySmall) }
                            ActionButton(if (paused) "RESUME" else "PAUSE", { paused = !paused }, Modifier.fillMaxWidth())
                        } else {
                            Text(addressError ?: "Set the HostAgent address for this computer.", color = Copper.Muted,
                                style = MaterialTheme.typography.bodySmall)
                            ActionButton("SET AGENT ADDRESS", { edit(computer) }, Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            items(snapshot?.sections.orEmpty(), key = { it.title }) { section ->
                BorderedPanel(section.title) {
                    val open = section.title in expandedSections
                    MonitoringDisclosure(
                        label = if (section.blocks.isEmpty()) "No readings reported"
                            else if (open) "Hide details" else "Show details",
                        name = section.title,
                        expanded = open,
                        enabled = section.blocks.isNotEmpty(),
                        toggle = { expandedSections = toggled(expandedSections, section.title) },
                    )
                    if (open) {
                        section.blocks.forEach { block ->
                            SectionDivider()
                            when {
                                section.title == NetworkSectionTitle && block.title != null -> {
                                    val id = block.title
                                    key(id) {
                                        val interfaceOpen = id in expandedInterfaces.orEmpty()
                                        MonitoringDisclosure(id, id, interfaceOpen, networkKind = block.networkKind) {
                                            expandedInterfaces = toggled(expandedInterfaces.orEmpty(), id)
                                        }
                                        if (interfaceOpen) MonitoringBlockContent(block.copy(title = null), samples)
                                    }
                                }
                                block.collapsible -> {
                                    val label = block.title.orEmpty()
                                    MonitoringDisclosure(label, label, processorsExpanded) {
                                        processorsExpanded = !processorsExpanded
                                    }
                                    if (processorsExpanded) MonitoringBlockContent(block.copy(title = null), samples)
                                }
                                else -> MonitoringBlockContent(block, samples)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonitoringDisclosure(
    label: String, name: String, expanded: Boolean, enabled: Boolean = true,
    networkKind: NetworkInterfaceKind? = null, toggle: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = Copper.Touch)
        .clickable(enabled = enabled, role = Role.Button, onClick = toggle,
            onClickLabel = if (expanded) "Collapse $name" else "Expand $name")
        .then(if (enabled) Modifier.semantics {
            stateDescription = if (expanded) "Expanded" else "Collapsed"
        } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
        Text(label, Modifier.weight(1f), color = if (enabled) Copper.Text else Copper.Muted,
            style = MaterialTheme.typography.labelLarge)
        if (networkKind != null) {
            val color = when (networkKind) {
                NetworkInterfaceKind.PHYSICAL -> Copper.Accent
                NetworkInterfaceKind.VIRTUAL -> Copper.Info
                NetworkInterfaceKind.UNKNOWN -> Copper.Muted
            }
            StatusIndicator(networkKind.label, color)
        }
        if (enabled) SettingsGlyph(if (expanded) SettingsIcon.DOWN else SettingsIcon.NEXT, tint = Copper.Accent)
    }
}

private fun toggled(open: List<String>, item: String) = ArrayList(if (item in open) open - item else open + item)

@Composable
private fun MonitoringBlockContent(block: MonitoringBlock, samples: List<MonitoringSample>) {
    block.title?.let { Text(it, color = Copper.Info, style = MaterialTheme.typography.labelLarge) }
    block.chart?.let { MonitoringPlot(it, samples) }
    block.readings.forEach { (label, value) -> KeyValue(label, value) }
    if (block.chart == null && block.readings.isEmpty()) {
        Text("No readings reported", color = Copper.Muted, style = MaterialTheme.typography.bodySmall)
    }
}

private val monitorTimeFormat = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
