package dev.wakectl.presentation.screens.settings

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.wakectl.R
import dev.wakectl.ui.theme.Copper
import dev.wakectl.ui.theme.WakectlTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class AppVersion(val name: String, val build: String)

@Composable
internal fun currentAppVersion(): AppVersion {
    val context = LocalContext.current
    return remember(context) {
        try {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            val build = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
            AppVersion(info.versionName ?: "—", build.toString())
        } catch (_: PackageManager.NameNotFoundException) {
            AppVersion("—", "—")
        }
    }
}

@Composable
internal fun AboutSettings() {
    val version = currentAppVersion()
    var document by rememberSaveable { mutableStateOf<AboutDocument?>(null) }

    val browser = LocalUriHandler.current
    var linkError by remember { mutableStateOf(false) }

    val openLink: (String) -> Unit = { url ->
        linkError = false
        try {
            browser.openUri(url)
        } catch (_: IllegalArgumentException) {
            linkError = true
        }
    }

    Column(
        Modifier.fillMaxWidth().background(Copper.Surface, Copper.Shape).padding(Copper.Gap),
        verticalArrangement = Arrangement.spacedBy(Copper.RowGap),
    ) {
        Text(WakectlWordmark, Modifier.horizontalScroll(rememberScrollState()).clearAndSetSemantics {},
            color = Copper.Accent, style = MaterialTheme.typography.bodySmall.copy(fontSize = 16.sp, lineHeight = 18.sp))
        AboutParagraph("Remote power management & system access")
        SettingsNote("v${version.name} · build ${version.build}", Copper.Info)
    }

    SettingsGroup("ABOUT THE PROJECT") {
        AboutParagraph("Wakectl is an open-source Android application designed for remote computer management. It combines Wake-on-LAN, MQTT-based power control, SSH terminal access and SFTP file management in a single interface.")
        AboutParagraph("Using an ESP32 controller, Wakectl allows you to power on your computer remotely, even when the operating system is not running. Once the computer is online, you can access its terminal, manage files and control its power state.")
        AboutParagraph("Wakectl is designed around self-hosting, privacy, configurable infrastructure and independence from proprietary remote management services.")
    }

    SettingsGroup("FEATURES") {
        listOf("Remote Wake-on-LAN", "Multi-computer management", "Configurable MQTT brokers", "SSH terminal",
            "SFTP file management", "Wireless ESP32 configuration", "Connection diagnostics and event logs").forEach {
            Row(horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                Text("·", color = Copper.Accent, style = MaterialTheme.typography.bodyMedium)
                Text(it, color = Copper.Text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    SettingsGroup("TECHNOLOGY") {
        AboutParagraph("ESP32-C3 · MQTT over TLS · SSH / SFTP")
    }

    SettingsGroup("DEVELOPER") {
        AboutParagraph("Developed by Rywent.")
        AboutLink("GitHub profile", "github.com/Rywent", true) { openLink("https://github.com/Rywent") }
    }

    SettingsGroup("PROJECT RESOURCES") {
        AboutLink("Project documentation", "README.md") { document = AboutDocument.README }
        AboutLink("Controller configuration", "esp32wakectl/SETTINGS.md") { document = AboutDocument.CONTROLLER_SETTINGS }
    }

    SettingsGroup("LEGAL") {
        ValuePreference("Project license", "Undeclared")
    }

    if (linkError) SettingsNote("No browser is available to open the link.", Copper.Error)
    document?.let { selected -> DocumentDialog(selected) { document = null } }
}

@Composable
private fun AboutParagraph(text: String) {
    Text(text, Modifier.padding(vertical = 3.dp), color = Copper.Text, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun AboutLink(label: String, detail: String, external: Boolean = false, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).heightIn(min = Copper.Touch),
        horizontalArrangement = Arrangement.spacedBy(Copper.RowGap),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = Copper.RowGap)) {
            Text(label, color = Copper.Info, style = MaterialTheme.typography.bodyMedium)
            SettingsNote(detail)
        }
        SettingsGlyph(if (external) SettingsIcon.EXTERNAL else SettingsIcon.NEXT, tint = Copper.Muted)
    }
}

private enum class AboutDocument(val title: String, val asset: String) {
    README("Project documentation", "README.md"),
    CONTROLLER_SETTINGS("Controller configuration", "SETTINGS.md"),
}

@Composable
private fun DocumentDialog(document: AboutDocument, close: () -> Unit) {
    val assets = LocalContext.current.assets

    val contents by produceState<String?>(null, document, assets) {
        value = withContext(Dispatchers.IO) {
            try {
                assets.open("about/${document.asset}").bufferedReader().use { it.readText() }
            } catch (_: IOException) {
                "This document could not be opened."
            }
        }
    }

    AlertDialog(onDismissRequest = close, shape = Copper.Shape,
        title = { Text(document.title) },
        text = {
            SelectionContainer {
                Text(contents ?: "Loading…", Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { SecondarySettingAction("Close", close) })
}

private val WakectlWordmark = """
                  _           _   _
     __ __ ____ _| |_____ __ | |_| |
     \ V  V / _` | / / -_) _|  _| |
      \_/\_/\__,_|_\_\___\__|\__|_|
""".trimIndent()

@Preview(widthDp = 360, heightDp = 740, showBackground = true, backgroundColor = 0xFF15191C)
@Composable
private fun AboutPreview() {
    WakectlTheme { SettingsPage("wakectl/settings/about") { AboutSettings() } }
}
