package dev.wakectl.presentation.screens.access

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import dev.wakectl.data.remote.ConnectionKind
import dev.wakectl.data.remote.ConnectionProfile
import dev.wakectl.data.remote.DeviceCatalog
import dev.wakectl.data.remote.SshProfile
import dev.wakectl.data.remote.deviceId
import dev.wakectl.presentation.WakectlUiState
import dev.wakectl.presentation.WakectlViewModel
import dev.wakectl.presentation.components.CopperDropdownMenu
import dev.wakectl.presentation.components.ActionButton
import dev.wakectl.presentation.components.BorderedPanel
import dev.wakectl.presentation.components.ConfigurationInput
import dev.wakectl.ui.theme.Copper

@Composable
internal fun RemoteAccessScreen(
    state: WakectlUiState,
    model: WakectlViewModel,
    kind: ConnectionKind,
    profile: ConnectionProfile?,
    back: () -> Unit,
) {
    val computers = state.catalog.computers
    val enabled = state.storageReady && !state.editing

    val id = rememberSaveable { profile?.id ?: deviceId() }
    var computerId by rememberSaveable { mutableStateOf(profile?.computerId) }
    var username by rememberSaveable { mutableStateOf(profile?.endpoint?.username.orEmpty()) }
    var address by rememberSaveable { mutableStateOf(profile?.endpoint?.host.orEmpty()) }
    var port by rememberSaveable { mutableStateOf(profile?.endpoint?.port ?: "22") }
    var choosingComputer by remember { mutableStateOf(false) }

    val computer = computers.firstOrNull { it.id == computerId }
    val endpoint = SshProfile(address, username, port)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Copper.Screen),
        verticalArrangement = Arrangement.spacedBy(Copper.Gap),
    ) {
        ActionButton("BACK", back, Modifier.fillMaxWidth(), !state.editing)
        BorderedPanel(if (profile == null) "NEW ${kind.name} PROFILE" else "${kind.name} PROFILE") {
            Box {
                ActionButton("Computer · ${computer?.name ?: "Select"}", { choosingComputer = true },
                    Modifier.fillMaxWidth(), enabled && computers.isNotEmpty())
                CopperDropdownMenu(choosingComputer, { choosingComputer = false }) {
                    computers.forEach {
                        DropdownMenuItem(text = { Text(it.name) }, onClick = {
                            computerId = it.id
                            choosingComputer = false
                        })
                    }
                }
            }

            ConfigurationInput("Username", username, { username = it }, null, enabled)
            ConfigurationInput("Address", address, { address = it }, null, enabled)
            ConfigurationInput("Port", port, { port = it }, null, enabled, KeyboardType.Number)
            if (computers.isEmpty()) Text("Add a computer in Home before saving a profile.", color = Copper.Muted)
            state.catalogError?.let { Text(it, color = Copper.Error) }
            ProfileEditorActions(enabled && computer != null && endpoint.address("ssh") != null,
                { model.saveConnectionProfile(ConnectionProfile(id, kind, computerId, endpoint), back) },
                profile?.let { { model.deleteConnectionProfile(it.id, back) } }, enabled)
        }
    }
}

@Composable
internal fun ConnectionProfileRows(
    catalog: DeviceCatalog,
    kind: ConnectionKind,
    edit: (ConnectionProfile) -> Unit,
    connect: (ConnectionProfile) -> Unit,
) {
    val profiles = catalog.connectionProfiles.filter { it.kind == kind }

    if (profiles.isEmpty()) Text("No ${kind.name} profiles.", color = Copper.Muted)

    for (profile in profiles) {
        val computer = catalog.computers.firstOrNull { it.id == profile.computerId }
        val endpoint = profile.endpoint

        Row(
            Modifier.fillMaxWidth().background(Copper.Surface, Copper.Shape)
                .border(Copper.Stroke, Copper.Border, Copper.Shape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "Edit ${kind.name} profile") { edit(profile) }
                    .padding(horizontal = Copper.Gap, vertical = Copper.RowGap),
            ) {
                Text(computer?.name ?: "Select a computer", color = Copper.Text,
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${endpoint.username}@${endpoint.host} · port ${endpoint.port}", color = Copper.Muted,
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { connect(profile) }, enabled = computer != null) {
                Text("Connect", color = if (computer == null) Copper.Muted else Copper.Accent,
                    style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun ProfileEditorActions(canSave: Boolean, save: () -> Unit, delete: (() -> Unit)?, enabled: Boolean) {
    var confirm by remember { mutableStateOf(false) }

    Row(horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
        ActionButton("SAVE", save, Modifier.weight(1f), canSave, primary = true)
        if (delete != null) ActionButton("DELETE", { confirm = true }, Modifier.weight(1f), enabled)
    }

    if (confirm && delete != null) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Delete this entry?") },
        confirmButton = { TextButton(onClick = { confirm = false; delete() }) { Text("Delete", color = Copper.Error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }, shape = Copper.Shape)
}
