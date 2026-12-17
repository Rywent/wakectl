package dev.wakectl.presentation.screens.controller

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.wakectl.data.remote.BrokerSettings
import dev.wakectl.data.remote.Computer
import dev.wakectl.data.remote.Controller
import dev.wakectl.data.remote.MqttBroker
import dev.wakectl.data.remote.TargetProtocol
import dev.wakectl.presentation.screens.settings.*
import dev.wakectl.ui.theme.Copper
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun ControllerScreen(
    back: () -> Unit,
    controller: Controller,
    computers: List<Computer>,
    broker: MqttBroker?,
    onProvisioned: (List<Computer>, String, String, String) -> Unit,
    viewModel: ControllerViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var code by remember(controller.id) { mutableStateOf("") }
    var replaceCode by remember(controller.id) { mutableStateOf(false) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.scan(code)
    }

    val wifiPanel = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (viewModel.wifiEnabled) {
            if (viewModel.allowed()) viewModel.scan(code) else permission.launch(viewModel.permissions)
        }
    }

    LaunchedEffect(state.config) {
        if (state.config != null) {
            code = ""
            replaceCode = false
        }
    }

    val legacy = computers.any { it.protocol == TargetProtocol.LEGACY }

    DisposableEffect(viewModel, controller.id) {
        viewModel.selectController(controller.id, legacy)
        onDispose { viewModel.leave() }
    }

    SettingsPage("wakectl/settings/controllers/setup") {
        SettingsGroup("WI-FI SETUP / ${controller.name}") {
            if (state.paired) SettingsNote("Pairing code saved for this controller.", Copper.Success)

            if (state.loadingPairingCode) {
                SettingsNote("Loading pairing settings…")
            } else if (state.config == null) {
                SettingsNote("Hold BOOT on the ESP32 for two seconds to open its setup network.")
                if (!viewModel.supported) SettingsNote("Android 10 or later is required.", Copper.Warning)

                if (!state.paired || replaceCode) {
                    SettingsField("Board pairing code", code, {
                        code = it
                        viewModel.updatePairingInput(it)
                    }, !state.connecting && !state.saving, keyboard = KeyboardType.Password, secret = true)
                    SettingsNote("Paste the 64-character code printed after flashing or by flash.py pair-info over USB.")
                    if (!state.paired) SettingsNote("Wakectl saves it after the first successful connection.")
                }

                if (state.paired) {
                    if (!replaceCode) SettingsNote("Wakectl uses the saved code automatically.")
                    SecondarySettingAction(if (replaceCode) "Use saved code" else "Replace pairing code", {
                        replaceCode = !replaceCode
                        if (!replaceCode) {
                            code = ""
                            viewModel.updatePairingInput("")
                        }
                    }, !state.connecting && !state.saving)
                }

                if (state.accessPassword == null) {
                    PrimarySettingAction(when {
                        state.connecting -> "Searching…"
                        state.accessPoint != null -> "Scan again"
                        else -> "Turn on Wi-Fi"
                    }, {
                        when {
                            !viewModel.wifiEnabled -> wifiPanel.launch(Intent(Settings.Panel.ACTION_WIFI))
                            viewModel.allowed() -> viewModel.scan(code)
                            else -> permission.launch(viewModel.permissions)
                        }
                    }, enabled = viewModel.supported && !state.connecting && !state.saving)
                }

                if (state.accessPassword != null) {
                    var revealPassword by remember { mutableStateOf(false) }
                    state.accessPoint?.let { ValuePreference("Setup SSID", it) }
                    if (revealPassword) state.accessPassword?.let { ValuePreference("Wi-Fi password", it) }
                    SecondarySettingAction(if (revealPassword) "Hide Wi-Fi password" else "Show Wi-Fi password",
                        { revealPassword = !revealPassword })
                    PrimarySettingAction(if (state.connecting) "Connecting…" else "Connect to ESP32",
                        { viewModel.connect(code) }, enabled = !state.connecting && !state.saving)
                }
            }

            state.message?.let { SettingsNote(it, Copper.Info) }
        }
        state.config?.let {
            EspConfiguration(it, controller, computers, broker, state.targetSlots, state.saving, back) { config, targets ->
                viewModel.save(config) {
                    onProvisioned(targets, config.optString("mac"), config.optString("pcIp"),
                        config.optInt("pcPort").takeIf { it > 0 }?.toString().orEmpty())
                }
            }
        }
    }
}

@Composable
private fun EspConfiguration(
    config: JSONObject, controller: Controller, computers: List<Computer>, broker: MqttBroker?, targetSlots: Int,
    saving: Boolean, back: () -> Unit, save: (JSONObject, List<Computer>) -> Unit,
) {
    val legacy = computers.firstOrNull { it.protocol == TargetProtocol.LEGACY }
    val namedComputers = computers.filter { it.protocol == TargetProtocol.TARGETED }
    val boardMac = config.optString("mac")
    val keepLegacy = legacy != null || targetSlots == 0 || boardMac.isNotEmpty()

    var ssid by remember(config) { mutableStateOf(config.optString("ssid")) }
    var wifiPassword by remember(config) { mutableStateOf(config.optString("wifiPassword")) }
    var mac by remember(config) { mutableStateOf(boardMac.ifEmpty { legacy?.mac.orEmpty() }) }

    val boardTargets = remember(config) {
        val entries = config.optJSONArray("targets")
        (0 until (entries?.length() ?: 0)).mapNotNull { entries?.optJSONObject(it) }
            .associate { it.optString("id") to it.optString("mac") }
    }
    val targetMacs = remember(config) { mutableStateMapOf<String, String>() }
    val targets = namedComputers.map {
        it.copy(mac = (targetMacs[it.id] ?: boardTargets[it.id]?.ifEmpty { it.mac } ?: it.mac).trim())
    }

    var host by remember(config) { mutableStateOf(config.optString("host").ifEmpty { broker?.host.orEmpty() }) }
    var port by remember(config) { mutableStateOf(config.optString("port").ifEmpty { broker?.port.orEmpty() }) }
    val savedToken = config.optString("user").takeIf { config.optString("password").isEmpty() }.orEmpty()
    var user by remember(config) { mutableStateOf(if (savedToken.isEmpty()) config.optString("user") else "") }
    var password by remember(config) { mutableStateOf(config.optString("password")) }
    var useToken by remember(config) { mutableStateOf(savedToken.isNotEmpty()) }
    var token by remember(config) { mutableStateOf(savedToken) }
    var device by remember(config) { mutableStateOf(config.optString("device").ifEmpty { controller.topic }) }

    val hasLocalLegacySettings = legacy != null && (legacy.mac.isNotEmpty() || legacy.localIp.isNotEmpty())
    var pcIp by remember(config) { mutableStateOf(if (hasLocalLegacySettings) legacy.localIp else config.optString("pcIp")) }
    var pcPort by remember(config) { mutableStateOf(if (hasLocalLegacySettings) legacy.probePort
        else config.optInt("pcPort").takeIf { it != 0 }?.toString().orEmpty()) }

    var attempted by remember(config) { mutableStateOf(false) }
    val editable = !saving

    val ssidError = "Enter a 1–32 byte network name.".takeIf { ssid.toByteArray().size !in 1..32 || '\u0000' in ssid }
    val wifiError = "Use 8–63 bytes, or leave empty for an open network.".takeIf {
        wifiPassword.isNotEmpty() && (wifiPassword.toByteArray().size !in 8..63 || '\u0000' in wifiPassword)
    }

    val topicError = "The device ID must match ${controller.topic}.".takeIf { device != controller.topic }
    val legacyMacError = "Enter the wired adapter MAC address.".takeIf {
        keepLegacy && (!TargetMac.matches(mac) || mac.take(2).toInt(16) and 1 != 0 || mac == "00:00:00:00:00:00")
    }
    val slotsError = when {
        targets.size <= targetSlots -> null
        targetSlots == 0 -> "Install firmware with named target support to sync these computers."
        else -> "This firmware supports up to $targetSlots computers per controller."
    }

    val legacyLan = Computer(id = controller.id, localIp = pcIp, probePort = pcPort)
    val invalidLegacyLan = keepLegacy && !legacyLan.lanProbeValid()
    val missingLegacyAddress = invalidLegacyLan && !legacyLan.copy(probePort = "22").lanProbeValid()
    val invalidLegacyPort = invalidLegacyLan && pcPort.toIntOrNull() !in 1..65535
    val duplicateMac = targets.map { it.mac.lowercase() }.distinct().size != targets.size ||
        (legacy != null && targets.any { it.mac.equals(mac, ignoreCase = true) })

    val mqtt = BrokerSettings(host, port.ifBlank { "8883" }, if (useToken) token.trim() else user,
        if (useToken) "" else password, device)
    val mqttErrors = if (host.isEmpty()) emptyMap() else mqtt.validation()

    val valid = ssidError == null && wifiError == null && topicError == null && legacyMacError == null &&
        slotsError == null && !invalidLegacyLan && !duplicateMac && targets.all { it.firmwareTargetValid() } && mqttErrors.isEmpty()

    SettingsGroup("HOME WI-FI") {
        SettingsField("2.4 GHz network name", ssid, { ssid = it }, editable, ssidError.takeIf { attempted })
        SettingsField("Wi-Fi password (optional)", wifiPassword, { wifiPassword = it }, editable,
            wifiError.takeIf { attempted }, KeyboardType.Password, secret = true)
    }

    if (keepLegacy) SettingsGroup("LEGACY TARGET") {
        SettingsField("Wired MAC address", mac, { mac = it }, editable, legacyMacError.takeIf { attempted }, KeyboardType.Ascii)
        SettingsField("Local IPv4 address (optional)", pcIp, { pcIp = it }, editable,
            "Enter a valid local IPv4 address.".takeIf { attempted && missingLegacyAddress }, KeyboardType.Uri)
        SettingsField("TCP port (optional)", pcPort, { pcPort = it }, editable,
            "Enter a port from 1 to 65535.".takeIf { attempted && invalidLegacyPort }, KeyboardType.Number)
    }

    if (targetSlots > 0 || targets.isNotEmpty()) SettingsGroup("REGISTERED TARGETS") {
        SettingsNote("Saving replaces the named targets on this board with the list below.")
        if (targets.isEmpty()) SettingsNote("No named computers assigned.")
        slotsError?.let { SettingsNote(it, Copper.Warning) }
        targets.forEach { target ->
            val macValid = target.copy(localIp = "", probePort = "").firmwareTargetValid()
            SettingsField("${target.name} · Wired MAC address", targetMacs[target.id] ?: target.mac,
                { targetMacs[target.id] = it }, editable,
                "Enter a valid unicast MAC address.".takeIf { attempted && !macValid }, KeyboardType.Ascii)
            if (attempted && !target.lanProbeValid()) SettingsNote("Check this computer’s LAN probe in Settings.", Copper.Error)
        }
        if (attempted && duplicateMac) SettingsNote("Use a different wired MAC for each assigned computer.", Copper.Error)
    }

    SettingsGroup("ESP32 MQTT") {
        SettingsField("Broker hostname (optional)", host, { host = it }, editable, mqttErrors["host"].takeIf { attempted }, KeyboardType.Uri)
        SettingsField("TLS port", port, { port = it }, editable, mqttErrors["port"].takeIf { attempted }, KeyboardType.Number)
        TogglePreference("Use token", "Send the token as the MQTT username.", useToken, { useToken = it }, editable)

        if (useToken) {
            SettingsField("ESP32 token", token, { token = it }, editable,
                "Use a token of up to 128 UTF-8 bytes.".takeIf { attempted && "username" in mqttErrors },
                KeyboardType.Password, secret = true)
        } else {
            SettingsField("ESP32 username", user, { user = it }, editable, mqttErrors["username"].takeIf { attempted })
            SettingsField("ESP32 password (optional)", password, { password = it }, editable,
                mqttErrors["password"].takeIf { attempted }, KeyboardType.Password, secret = true)
        }

        SettingsField("Device ID", device, { device = it }, editable, topicError.takeIf { attempted }, KeyboardType.Ascii)
    }

    if (attempted && !valid) SettingsNote("Review the setup fields above.", Copper.Error)
    SettingsFormActions(editable, saving, {
        attempted = true
        if (valid) {
            val next = JSONObject().put("ssid", ssid).put("wifiPassword", wifiPassword).put("mac", if (keepLegacy) mac else "")
                .put("host", host).put("port", if (host.isEmpty()) port.toIntOrNull()?.takeIf { it in 1..65535 } ?: 8883 else mqtt.port.toInt())
                .put("user", mqtt.username).put("password", mqtt.password).put("device", device)
            if (keepLegacy && pcIp.isNotEmpty()) next.put("pcIp", pcIp).put("pcPort", pcPort.toInt())

            if (targetSlots > 0) {
                val registry = JSONArray()
                targets.forEach {
                    registry.put(JSONObject().put("id", it.id).put("mac", it.mac)
                        .put("pcIp", it.localIp).put("pcPort", it.probePort.toIntOrNull() ?: 0))
                }
                next.put("targets", registry)
            }

            save(next, targets)
        }
    }, back)
}

private val TargetMac = Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")
