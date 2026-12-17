package dev.wakectl.presentation.screens.settings

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.tooling.preview.Preview
import dev.wakectl.presentation.Availability
import dev.wakectl.presentation.Link
import dev.wakectl.presentation.WakectlUiState
import dev.wakectl.presentation.screens.terminal.TerminalPreferences
import dev.wakectl.ui.theme.Copper
import dev.wakectl.ui.theme.WakectlTheme

internal enum class SettingsSection(val title: String, val path: String, val icon: SettingsIcon) {
    COMPUTERS("Computers", "computers", SettingsIcon.COMPUTER),
    CONTROLLERS("Controllers", "controllers", SettingsIcon.CONTROLLER),
    BROKERS("MQTT Brokers", "brokers", SettingsIcon.BROKER),
    GENERAL("General", "general", SettingsIcon.TUNE),
    APPEARANCE("Appearance", "appearance", SettingsIcon.DISPLAY),
    SECURITY("Security", "security", SettingsIcon.SHIELD),
    ABOUT("About", "about", SettingsIcon.INFO),
}

@Composable
internal fun SettingsOverview(
    state: WakectlUiState, lightTerminal: Boolean, fontSize: Int, autoReconnect: Boolean, open: (SettingsSection) -> Unit,
) {
    val catalog = state.catalog

    val details = mapOf(
        SettingsSection.COMPUTERS to state.countLabel(catalog.computers.size, "computer"),
        SettingsSection.CONTROLLERS to state.countLabel(catalog.controllers.size, "controller"),
        SettingsSection.BROKERS to state.countLabel(catalog.brokers.size, "broker"),
        SettingsSection.GENERAL to "SSH auto-reconnect ${if (autoReconnect) "on" else "off"}",
        SettingsSection.APPEARANCE to "${if (lightTerminal) "Light" else "Dark"} terminal · $fontSize sp",
        SettingsSection.SECURITY to "Information · SSH, Android Keystore and TLS",
        SettingsSection.ABOUT to "Version ${currentAppVersion().name} · Project and legal",
    )

    SettingsPage("wakectl/settings") {
        OverviewGroup("INFRASTRUCTURE", listOf(SettingsSection.COMPUTERS, SettingsSection.CONTROLLERS, SettingsSection.BROKERS),
            details, open)
        OverviewGroup("PREFERENCES", listOf(SettingsSection.GENERAL, SettingsSection.APPEARANCE, SettingsSection.SECURITY),
            details, open)
        OverviewGroup("APPLICATION", listOf(SettingsSection.ABOUT), details, open)
    }
}

@Composable
private fun OverviewGroup(
    title: String, sections: List<SettingsSection>, details: Map<SettingsSection, String>, open: (SettingsSection) -> Unit,
) {
    SettingsGroup(title) {
        sections.forEach { section ->
            SettingsNavigationItem(section.title, details.getValue(section), section.icon) { open(section) }
        }
    }
}

private fun WakectlUiState.countLabel(count: Int, singular: String) = when {
    loading -> "Loading saved settings…"
    !storageReady -> "Settings unavailable"
    count == 1 -> "1 $singular configured"
    else -> "$count ${singular}s configured"
}

@Composable
internal fun SettingsSectionScreen(
    state: WakectlUiState,
    section: SettingsSection,
    preferences: TerminalPreferences,
    connectedComputers: Set<String>,
    edit: (String) -> Unit,
) {
    val add = when (section) {
        SettingsSection.COMPUTERS -> "Add computer"
        SettingsSection.CONTROLLERS -> "Add controller"
        SettingsSection.BROKERS -> "Add broker"
        else -> null
    }

    SettingsPage("wakectl/settings/${section.path}", action = {
        if (add != null) AddSettingAction(add, { edit("new") }, state.storageReady && !state.editing)
    }) {
        if (add != null && !state.storageReady) {
            SettingsNote(if (state.loading) "Loading saved settings…" else
                state.catalogError ?: "Settings could not be loaded.", if (state.loading) Copper.Muted else Copper.Error)
        } else when (section) {
            SettingsSection.COMPUTERS -> ComputerList(state, connectedComputers, edit)
            SettingsSection.CONTROLLERS -> ControllerList(state, edit)
            SettingsSection.BROKERS -> BrokerList(state, edit)
            SettingsSection.GENERAL -> GeneralSettings(preferences)
            SettingsSection.APPEARANCE -> AppearanceSettings(preferences)
            SettingsSection.SECURITY -> SecuritySettings()
            SettingsSection.ABOUT -> AboutSettings()
        }
    }
}

@Composable
private fun ComputerList(state: WakectlUiState, connectedComputers: Set<String>, edit: (String) -> Unit) {
    val catalog = state.catalog

    SettingsGroup("COMPUTERS") {
        if (catalog.computers.isEmpty()) SettingsEmpty("No computers configured.",
            "Add a computer to assign a controller or create connection profiles.", "Add computer", !state.editing, edit)

        catalog.computers.forEach { computer ->
            val runtime = state.computers[computer.id]
            val availability = if (computer.id in connectedComputers || runtime?.lanReachable == true || runtime?.ssh == Availability.ONLINE)
                Availability.ONLINE else Availability.UNKNOWN
            val controller = catalog.controllers.firstOrNull { it.id == computer.controllerId }?.name ?: "No controller"
            val detail = listOfNotNull(controller, computer.localIp.ifEmpty { null }).joinToString(" · ")
            SettingsEntityItem(computer.name, detail, if (runtime?.checking == true || runtime?.sshChecking == true)
                "CHECKING" else availability.name, availability.settingsColor()) { edit(computer.id) }
        }
    }
}

@Composable
private fun ControllerList(state: WakectlUiState, edit: (String) -> Unit) {
    val catalog = state.catalog

    SettingsGroup("CONTROLLERS") {
        if (catalog.controllers.isEmpty()) SettingsEmpty("No controllers configured.",
            "Add an ESP32 controller to set up Wake-on-LAN.", "Add controller", !state.editing, edit)

        catalog.controllers.forEach { controller ->
            val runtime = state.controllers[controller.id]
            val status = when {
                runtime?.checking == true -> "CHECKING"
                catalog.mqtt(controller) == null -> "UNCONFIGURED"
                runtime?.link != null && runtime.link != Link.ONLINE -> runtime.link.label
                else -> (runtime?.availability ?: Availability.UNKNOWN).name
            }
            val broker = catalog.brokers.firstOrNull { it.id == controller.brokerId }?.name ?: "No broker"
            val tint = when (status) {
                "ONLINE" -> Copper.Success
                "OFFLINE" -> Copper.Error
                else -> Copper.Muted
            }
            SettingsEntityItem(controller.name, "${controller.topic} · $broker", status, tint) { edit(controller.id) }
        }
    }
}

@Composable
private fun BrokerList(state: WakectlUiState, edit: (String) -> Unit) {
    SettingsGroup("MQTT BROKERS") {
        if (state.catalog.brokers.isEmpty()) SettingsEmpty("No brokers configured.",
            "Add the MQTT endpoint used by your ESP32 controllers.", "Add broker", !state.editing, edit)

        state.catalog.brokers.forEach { broker ->
            val check = state.brokers[broker.id]
            val connections = state.catalog.controllers.filter { it.brokerId == broker.id }
                .mapNotNull { state.controllers[it.id]?.link }
            val status = when {
                check?.busy == true -> "TESTING"
                Link.ONLINE in connections -> "CONNECTED"
                Link.RECONNECTING in connections -> "RECONNECTING"
                Link.CONNECTING in connections -> "CONNECTING"
                Link.OFFLINE in connections -> "OFFLINE"
                check?.message != null -> "TESTED"
                else -> "UNTESTED"
            }
            val tint = when (status) {
                "CONNECTED" -> Copper.Success
                "OFFLINE" -> Copper.Error
                else -> Copper.Muted
            }
            SettingsEntityItem(broker.name, "${broker.host}:${broker.port}", status, tint) { edit(broker.id) }
        }
    }
}

@Composable
private fun SettingsEmpty(title: String, detail: String, action: String, enabled: Boolean, edit: (String) -> Unit) {
    SettingsNote(title, Copper.Text)
    SettingsNote(detail)
    Row { PrimarySettingAction(action, { edit("new") }, enabled) }
}

@Composable
private fun GeneralSettings(preferences: TerminalPreferences) {
    var reconnect by remember { mutableStateOf(preferences.autoReconnect) }

    SettingsGroup("SSH SESSIONS") {
        TogglePreference("Automatic reconnect", "Retry new SSH sessions when their connections drop.", reconnect, {
            reconnect = it
            preferences.autoReconnect = it
        })
    }

    SettingsGroup("CONTROLLERS") {
        ValuePreference("Availability checks", "On demand", "Run a check from a controller or computer.")
    }
}

@Composable
private fun AppearanceSettings(preferences: TerminalPreferences) {
    var fontSize by remember { mutableIntStateOf(preferences.fontSize) }
    var light by remember { mutableStateOf(preferences.light) }

    SettingsGroup("TERMINAL DISPLAY") {
        ValuePreference("Font size", "$fontSize sp")
        SettingsSlider("Terminal font size", fontSize, TerminalPreferences.FontSizeRange, { fontSize = it }) {
            preferences.fontSize = fontSize
        }

        TogglePreference("Light palette", "Use a light background in the SSH terminal.", light, {
            light = it
            preferences.light = it
        })
    }
}

@Composable
private fun SecuritySettings() {
    SettingsGroup("SSH") {
        ValuePreference("Server fingerprints", "Required", "Verify a server fingerprint before trusting it.")
        ValuePreference("Saved credentials", "Android Keystore", "Saved passwords and private keys are encrypted.")
    }

    SettingsGroup("MQTT & ESP32") {
        ValuePreference("Broker transport", "TLS", "Use broker ACLs scoped to the controller’s topics.")
        ValuePreference("Controller setup", "Pairing code", "Wi-Fi setup requires the code generated when the board was flashed.")
    }
}

@Preview(widthDp = 360, heightDp = 740, showBackground = true, backgroundColor = 0xFF15191C)
@Composable
private fun SettingsOverviewPreview() {
    WakectlTheme { SettingsOverview(WakectlUiState(storageReady = true, loading = false), false, 15, false) {} }
}

@Preview(widthDp = 360, heightDp = 740, showBackground = true, backgroundColor = 0xFF15191C)
@Composable
private fun SettingsSecurityPreview() {
    WakectlTheme { SettingsPage("wakectl/settings/security") { SecuritySettings() } }
}
