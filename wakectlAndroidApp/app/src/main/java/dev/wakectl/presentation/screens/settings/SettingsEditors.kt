package dev.wakectl.presentation.screens.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType
import dev.wakectl.data.remote.BrokerSettings
import dev.wakectl.data.remote.Computer
import dev.wakectl.data.remote.Controller
import dev.wakectl.data.remote.HostAgent
import dev.wakectl.data.remote.MqttBroker
import dev.wakectl.data.remote.TargetProtocol
import dev.wakectl.data.remote.deviceId
import dev.wakectl.presentation.Availability
import dev.wakectl.presentation.WakectlUiState
import dev.wakectl.presentation.WakectlViewModel
import dev.wakectl.presentation.components.clockLabel
import dev.wakectl.ui.theme.Copper

@Composable
internal fun SettingsEditorScreen(
    state: WakectlUiState,
    model: WakectlViewModel,
    section: SettingsSection,
    id: String,
    back: () -> Unit,
    provision: (Controller) -> Unit,
    testSsh: (Computer) -> Unit,
) {
    val catalog = state.catalog
    val computer = catalog.computers.firstOrNull { it.id == id }
    val controller = catalog.controllers.firstOrNull { it.id == id }
    val broker = catalog.brokers.firstOrNull { it.id == id }

    val exists = when (section) {
        SettingsSection.COMPUTERS -> computer != null
        SettingsSection.CONTROLLERS -> controller != null
        SettingsSection.BROKERS -> broker != null
        else -> false
    }
    val adding = id == "new"
    val suffix = if (adding) "new" else "edit"

    SettingsPage("wakectl/settings/${section.path}/$suffix") {
        if (!state.storageReady) {
            SettingsNote(if (state.loading) "Loading saved settings…" else
                state.catalogError ?: "Settings could not be loaded.", if (state.loading) Copper.Muted else Copper.Error)
        } else if (!adding && !exists) {
            SettingsNote("This entry is no longer available.")
        } else {
            when (section) {
                SettingsSection.COMPUTERS -> ComputerEditor(state, model, computer, back, testSsh)
                SettingsSection.CONTROLLERS -> ControllerEditor(state, model, controller, back, provision)
                SettingsSection.BROKERS -> BrokerEditor(state, model, broker, back)
                else -> Unit
            }
        }
    }
}

@Composable
private fun ComputerEditor(
    state: WakectlUiState, model: WakectlViewModel, saved: Computer?, back: () -> Unit, testSsh: (Computer) -> Unit,
) {
    val id = rememberSaveable { saved?.id ?: deviceId() }
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var controllerId by rememberSaveable { mutableStateOf(saved?.controllerId) }
    var lan by rememberSaveable { mutableStateOf(saved?.localIp.orEmpty()) }
    var port by rememberSaveable { mutableStateOf(saved?.probePort.orEmpty()) }
    var agentAddress by rememberSaveable { mutableStateOf(saved?.agentAddress.orEmpty()) }
    var attempted by rememberSaveable { mutableStateOf(false) }

    val enabled = !state.editing
    val candidate = (saved ?: Computer(id = id)).copy(name = name.trim(), controllerId = controllerId,
        localIp = lan.trim(), probePort = port.trim(), agentAddress = agentAddress.trim(),
        protocol = if (controllerId == saved?.controllerId) saved?.protocol ?: TargetProtocol.TARGETED else TargetProtocol.TARGETED)

    val nameError = "Enter a computer name.".takeIf { candidate.name.isEmpty() }
    val lanError = "Enter a valid local IPv4 address.".takeIf {
        !candidate.lanProbeValid() && !candidate.copy(probePort = "22").lanProbeValid()
    }
    val portError = "Enter a port from 1 to 65535.".takeIf {
        (candidate.localIp.isNotEmpty() || candidate.probePort.isNotEmpty()) && candidate.probePort.toIntOrNull() !in 1..65535
    }
    val agentError = HostAgent.addressError(candidate.agentAddress)

    SettingsGroup("COMPUTER") {
        SettingsField("Name", name, { name = it.take(80) }, enabled, nameError.takeIf { attempted })
        SettingsPicker("Wake controller", controllerId, state.catalog.controllers.map { it.id to it.name }, enabled) {
            controllerId = it
        }

        if (controllerId != null && (saved?.wakeReady != true || !saved.sameTarget(candidate)))
            SettingsNote("Sync this target in the controller’s Setup via Wi-Fi.")
    }

    SettingsGroup("LAN PROBE") {
        SettingsNote("Leave both fields empty to skip the controller’s TCP reachability probe.")
        SettingsField("Local IPv4 address", lan, { lan = it.take(15) }, enabled, lanError.takeIf { attempted }, KeyboardType.Uri)
        SettingsField("TCP port", port, { port = it.take(5) }, enabled, portError.takeIf { attempted }, KeyboardType.Number)
    }

    SettingsGroup("HOST AGENT") {
        SettingsField("Agent address", agentAddress, { agentAddress = it.take(512) }, enabled,
            agentError.takeIf { attempted }, KeyboardType.Uri)
        SettingsNote("Use the computer’s LAN or NetBird address and the HostAgent port.")
    }

    FormFeedback(state, attempted && (nameError != null || !candidate.lanProbeValid() || agentError != null))
    SettingsFormActions(enabled, state.editing, {
        attempted = true
        if (nameError == null && candidate.lanProbeValid() && agentError == null) model.save(candidate, back)
    }, back)

    if (saved?.ssh != null) {
        val status = state.computers[saved.id]

        SettingsGroup("CONNECTION TEST") {
            status?.sshCheckedAt?.let { time ->
                ValuePreference("Last SSH check", clockLabel(time), status.ssh.name, status.ssh.settingsColor())
            }
            status?.sshError?.let { SettingsNote(it, Copper.Warning) }
            SecondarySettingAction(if (status?.sshChecking == true) "Testing SSH…" else "Test saved SSH",
                { testSsh(saved) }, enabled && status?.sshChecking != true)
        }
    }

    if (saved != null) SettingsGroup("REMOVE COMPUTER") {
        DestructiveSettingAction("Delete computer",
            "Remove ${saved.name} from Wakectl? Its connection profiles will need a new computer assignment.",
            { model.deleteComputer(saved.id, back) }, enabled)
    }
}

@Composable
private fun ControllerEditor(
    state: WakectlUiState, model: WakectlViewModel, saved: Controller?, back: () -> Unit, provision: (Controller) -> Unit,
) {
    val id = rememberSaveable { saved?.id ?: deviceId() }
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var topic by rememberSaveable { mutableStateOf(saved?.topic.orEmpty()) }
    var brokerId by rememberSaveable { mutableStateOf(saved?.brokerId) }
    var attempted by rememberSaveable { mutableStateOf(false) }

    val enabled = !state.editing
    val candidate = Controller(id, name.trim(), topic.trim(), brokerId)

    val nameError = "Enter a controller name.".takeIf { candidate.name.isEmpty() }
    val topicError = BrokerSettings(device = candidate.topic).validation()["device"]

    SettingsGroup("CONTROLLER") {
        SettingsField("Name", name, { name = it.take(80) }, enabled, nameError.takeIf { attempted })
    }

    SettingsGroup("MQTT ROUTING") {
        SettingsField("Device topic ID", topic, { topic = it }, enabled, topicError.takeIf { attempted }, KeyboardType.Ascii)
        SettingsPicker("Broker", brokerId, state.catalog.brokers.map { it.id to it.name }, enabled) { brokerId = it }
    }

    FormFeedback(state, attempted && (nameError != null || topicError != null))
    SettingsFormActions(enabled, state.editing, {
        attempted = true
        if (nameError == null && topicError == null) model.save(candidate, back)
    }, back)

    if (saved != null) {
        val connection = state.controllers[saved.id]
        val availability = connection?.availability ?: Availability.UNKNOWN

        SettingsGroup("CONNECTION & SETUP") {
            ValuePreference("Assigned computers", state.catalog.computers.count { it.controllerId == saved.id }.toString())
            ValuePreference("Availability", availability.name, connection?.lastCheck?.let { "Last checked ${clockLabel(it)}" },
                availability.settingsColor())
            connection?.error?.let { SettingsNote(it, Copper.Warning) }
            SecondarySettingAction(if (connection?.checking == true) "Testing controller…" else "Test saved controller",
                { model.testController(saved.id) }, enabled && state.catalog.mqtt(saved) != null && connection?.checking != true)
            SecondarySettingAction("Setup via Wi-Fi", { provision(saved) }, enabled)
        }

        SettingsGroup("REMOVE CONTROLLER") {
            DestructiveSettingAction("Delete controller",
                "Remove ${saved.name} from Wakectl? Computers assigned to it will lose Wake-on-LAN until reassigned.",
                { model.deleteController(saved.id, back) }, enabled)
        }
    }
}

@Composable
private fun BrokerEditor(state: WakectlUiState, model: WakectlViewModel, saved: MqttBroker?, back: () -> Unit) {
    val id = rememberSaveable { saved?.id ?: deviceId() }
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var host by rememberSaveable { mutableStateOf(saved?.host.orEmpty()) }
    var port by rememberSaveable { mutableStateOf(saved?.port ?: "8883") }
    val savedToken = saved != null && saved.password.isEmpty()
    var username by rememberSaveable { mutableStateOf(if (savedToken) "" else saved?.username.orEmpty()) }
    var password by remember { mutableStateOf(saved?.password.orEmpty()) }
    var token by remember { mutableStateOf(if (savedToken) saved.username else "") }
    var tokenMode by rememberSaveable { mutableStateOf(savedToken) }
    var attempted by rememberSaveable { mutableStateOf(false) }

    val enabled = !state.editing
    val candidate = MqttBroker(id, name.trim(), host.trim(), port.trim(),
        if (tokenMode) token.trim() else username.trim(), if (tokenMode) "" else password)

    val errors = candidate.settings("test").validation()

    SettingsGroup("BROKER ENDPOINT") {
        SettingsField("Name", name, { name = it.take(80) }, enabled,
            "Enter a broker name.".takeIf { attempted && candidate.name.isEmpty() })
        SettingsField("Hostname", host, { host = it }, enabled, errors["host"].takeIf { attempted }, KeyboardType.Uri)
        SettingsField("TLS port", port, { port = it.take(5) }, enabled, errors["port"].takeIf { attempted }, KeyboardType.Number)
    }

    SettingsGroup("AUTHENTICATION") {
        TogglePreference("Use token", "Send the token as the MQTT username.", tokenMode, { tokenMode = it }, enabled)
        if (tokenMode) {
            SettingsField("Token", token, { token = it }, enabled,
                "Enter a token of up to 128 UTF-8 bytes.".takeIf { attempted && "username" in errors }, KeyboardType.Password, secret = true)
        } else {
            SettingsField("Username", username, { username = it }, enabled, errors["username"].takeIf { attempted })
            SettingsField("Password (optional)", password, { password = it }, enabled,
                errors["password"].takeIf { attempted }, KeyboardType.Password, secret = true)
        }
    }

    FormFeedback(state, attempted && (candidate.name.isEmpty() || errors.isNotEmpty()))
    SettingsFormActions(enabled, state.editing, {
        attempted = true
        if (candidate.name.isNotEmpty() && errors.isEmpty()) model.save(candidate, back)
    }, back)

    if (saved != null) {
        val check = state.brokers[saved.id]

        SettingsGroup("CONNECTION TEST") {
            check?.message?.let { SettingsNote(it, Copper.Info) }
            SecondarySettingAction(if (check?.busy == true) "Testing broker…" else "Test saved broker",
                { model.testBroker(saved.id) }, enabled && check?.busy != true)
        }

        SettingsGroup("REMOVE BROKER") {
            DestructiveSettingAction("Delete broker",
                "Remove ${saved.name} from Wakectl? Controllers using it will need a new broker.",
                { model.deleteBroker(saved.id, back) }, enabled)
        }
    }
}

@Composable
private fun FormFeedback(state: WakectlUiState, invalid: Boolean) {
    if (invalid) SettingsNote("Review the highlighted fields.", Copper.Error)
    else state.catalogError?.let { Text(it, color = Copper.Error) }
}
