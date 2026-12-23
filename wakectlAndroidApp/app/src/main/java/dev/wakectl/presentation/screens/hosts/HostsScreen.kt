package dev.wakectl.presentation.screens.hosts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.wakectl.data.local.LogEntry
import dev.wakectl.data.remote.Computer
import dev.wakectl.data.remote.ssh.HostPower
import dev.wakectl.presentation.Availability
import dev.wakectl.presentation.ComputerState
import dev.wakectl.presentation.Link
import dev.wakectl.presentation.Wake
import dev.wakectl.presentation.WakectlUiState
import dev.wakectl.presentation.components.*
import dev.wakectl.presentation.screens.settings.SettingsGlyph
import dev.wakectl.presentation.screens.settings.SettingsIcon
import dev.wakectl.presentation.screens.terminal.SshStatus
import dev.wakectl.presentation.screens.terminal.TerminalTab
import dev.wakectl.ui.theme.Copper

@Composable
internal fun HostsScreen(
    state: WakectlUiState,
    tabs: List<TerminalTab>,
    detailId: String? = null,
    events: List<LogEntry> = emptyList(),
    select: (Computer) -> Unit,
    add: () -> Unit,
    edit: (Computer) -> Unit,
    wake: (String) -> Unit,
    refresh: (Computer) -> Unit,
    remote: (Computer, Boolean) -> Unit,
    power: (Computer, HostPower) -> Unit,
    back: () -> Unit,
    openLogs: (Computer) -> Unit,
    openSystem: (Computer) -> Unit,
    openMonitoring: (Computer) -> Unit,
) {
    var confirmation by remember { mutableStateOf<Pair<Computer, HostPower>?>(null) }
    val computers = if (detailId == null) state.catalog.computers else state.catalog.computers.filter { it.id == detailId }

    Column(Modifier.fillMaxSize()) {
        if (detailId != null) {
            val computer = computers.firstOrNull()
            val connection = state.controllers[computer?.controllerId]?.link

            Row(Modifier.fillMaxWidth().background(Copper.Background).heightIn(min = 56.dp)
                .padding(end = Copper.Screen), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back, modifier = Modifier.size(Copper.Touch)) {
                    SettingsGlyph(SettingsIcon.BACK, "Back to computers", Copper.Accent)
                }
                Text("wakectl", Modifier.weight(1f), color = Copper.Accent, style = MaterialTheme.typography.titleLarge)

                if (connection != null && connection != Link.UNCONFIGURED) {
                    StatusIndicator(connection.label, if (connection == Link.ONLINE) Copper.Success else Copper.Muted)
                }
            }

            SectionDivider()
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Copper.Screen),
            verticalArrangement = Arrangement.spacedBy(Copper.Gap)) {
            if (detailId == null) item {
                ActionButton("ADD COMPUTER", add, Modifier.fillMaxWidth(), state.storageReady)
            }

            if (computers.isEmpty()) item {
                BorderedPanel("COMPUTERS") {
                    Text(when {
                        state.loading -> "Loading computers…"
                        !state.storageReady -> state.catalogError ?: "Computer settings could not be loaded."
                        detailId != null -> "Computer no longer exists."
                        else -> "Add a computer and assign its Wake-on-LAN controller or SSH host."
                    }, color = Copper.Muted)
                }
            }

            items(computers, key = { it.id }) { computer ->
                val current = state.computers[computer.id] ?: ComputerState()

                val active = tabs.any { it.computerId == computer.id && it.profile == computer.ssh && it.status == SshStatus.CONNECTED }
                val ssh = if (active) Availability.ONLINE else current.ssh
                val pc = if (ssh == Availability.ONLINE || current.lanReachable) Availability.ONLINE else Availability.UNKNOWN

                val controller = state.catalog.controllers.firstOrNull { it.id == computer.controllerId }
                val link = state.controllers[computer.controllerId]

                val lastCheck = listOfNotNull(current.lastCheck, current.sshCheckedAt).maxOrNull()

                if (detailId == null) {
                    Row(Modifier.fillMaxWidth().clickable { select(computer) }.padding(Copper.RowGap),
                        horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                        BorderedPanel("HOST") {
                            Text(computer.name, color = Copper.Text, style = MaterialTheme.typography.titleLarge)
                            KeyValue("PC", pc.name, pc.color())
                            KeyValue("Controller", link?.availability?.name ?: "UNKNOWN",
                                (link?.availability ?: Availability.UNKNOWN).color())
                            KeyValue("SSH", if (computer.ssh == null) "UNCONFIGURED" else ssh.name, ssh.color())
                        }
                    }
                } else {
                    val broker = state.catalog.brokers.firstOrNull { it.id == controller?.brokerId }

                    BorderedPanel("HOST", Modifier.clickable(
                        onClickLabel = "Open system information", role = Role.Button,
                        onClick = { openSystem(computer) },
                    )) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(computer.name, Modifier.weight(1f), color = Copper.Text,
                                style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = { edit(computer) }, modifier = Modifier.heightIn(min = Copper.Touch)) {
                                Text("Edit", color = Copper.Info, style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        KeyValue("PC status", pc.name, if (pc == Availability.UNKNOWN) Copper.Warning else pc.color())

                        val localAddress = if (current.lanReachable) current.localAddress else current.sshLocalAddress ?: current.localAddress
                        KeyValue("Local address", localAddress ?: "—")
                        KeyValue("Wake controller", link?.availability?.name ?: "UNASSIGNED",
                            link?.availability?.color() ?: Copper.Muted)

                        KeyValue("Last checked", lastCheck?.let(::clockLabel) ?: "—")
                        Row(Modifier.fillMaxWidth().padding(vertical = Copper.RowGap),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("System information", Modifier.weight(1f), color = Copper.Info,
                                style = MaterialTheme.typography.labelLarge)
                            SettingsGlyph(SettingsIcon.NEXT, tint = Copper.Info)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                            ActionButton("REFRESH", { refresh(computer) }, Modifier.weight(1f),
                                !current.checking && !current.sshChecking && !current.wake.inProgress)
                            ActionButton("MONITORING", { openMonitoring(computer) }, Modifier.weight(1f))
                        }
                    }

                    BorderedPanel("POWER CONTROL") {
                        Row(horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                            ActionButton(if (current.wake.inProgress) current.wake.label else "TURN ON",
                                { wake(computer.id) }, Modifier.weight(1f),
                                !current.checking && !current.wake.inProgress && computer.wakeReady && state.catalog.route(computer) != null,
                                primary = true)
                            ActionButton("TURN OFF", { confirmation = computer to HostPower.POWER_OFF }, Modifier.weight(1f),
                                computer.ssh != null && !current.powerPending)
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                            ActionButton("REBOOT", { confirmation = computer to HostPower.REBOOT }, Modifier.weight(1f),
                                computer.ssh != null && !current.powerPending)
                            ActionButton("SUSPEND", { confirmation = computer to HostPower.SUSPEND }, Modifier.weight(1f),
                                computer.ssh != null && !current.powerPending)
                        }

                        current.wake.takeIf { it != Wake.IDLE && !it.inProgress }?.let { Text(it.label, color = Copper.Info) }
                        current.powerMessage?.let { Text(it, color = Copper.Info) }
                    }

                    BorderedPanel("CONNECTION") {
                        val mqttOnline = link?.link == Link.ONLINE
                        KeyValue("MQTT", link?.link?.label ?: "NOT CONFIGURED",
                            if (mqttOnline) Copper.Success else Copper.Muted)
                        KeyValue("Broker", broker?.host ?: "—")
                        KeyValue("Port", broker?.port ?: "—")
                        KeyValue("TLS", if (mqttOnline) "VERIFIED" else "—", if (mqttOnline) Copper.Success else Copper.Muted)
                        KeyValue("Controller", controller?.name ?: "UNASSIGNED")
                        KeyValue("SSH", when {
                            computer.ssh == null -> "NOT CONFIGURED"
                            current.sshChecking -> "CHECKING"
                            else -> ssh.name
                        }, ssh.color())
                        computer.ssh?.let { KeyValue("SSH host", "${it.username}@${it.host}:${it.port}") }

                        Row(horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                            ActionButton("TERMINAL", { remote(computer, false) }, Modifier.weight(1f), computer.ssh != null)
                            ActionButton("FILES", { remote(computer, true) }, Modifier.weight(1f), computer.ssh != null)
                        }

                        if (!active) current.sshError?.let { Text(it, color = Copper.Warning) }

                        if (controller != null && !computer.wakeReady)
                            Text("Save this computer on the ESP32 to enable Wake and the LAN probe.", color = Copper.Muted)

                        current.error?.let { Text(it, color = Copper.Warning) }
                    }

                    val latest = events.asReversed().asSequence().filter {
                        it.computerId == computer.id || (computer.controllerId != null && it.controllerId == computer.controllerId)
                    }.take(5).toList()

                    BorderedPanel("EVENT LOG") {
                        if (latest.isEmpty()) Text("No events for this device yet.", color = Copper.Muted)
                        latest.forEach { EventLogRow(it) }
                        ActionButton("OPEN LOG", { openLogs(computer) }, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }

    confirmation?.let { (computer, action) ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text("${action.label} ${computer.name}?") },
            text = { Text("Send the power command to ${computer.ssh?.host} using verified SSH.") },
            confirmButton = { TextButton(onClick = { confirmation = null; power(computer, action) }) { Text(action.label) } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Cancel") } }, shape = Copper.Shape)
    }
}

private fun Availability.color() = when (this) {
    Availability.ONLINE -> Copper.Success
    Availability.OFFLINE -> Copper.Error
    Availability.UNKNOWN -> Copper.Muted
}
