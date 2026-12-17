package dev.wakectl.presentation.screens.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.wakectl.R
import dev.wakectl.data.remote.ConnectionKind
import dev.wakectl.data.remote.ConnectionProfile
import dev.wakectl.data.remote.DeviceCatalog
import dev.wakectl.presentation.screens.access.ConnectionProfileRows
import dev.wakectl.data.remote.ssh.HostPower
import dev.wakectl.data.remote.ssh.SshConnection
import dev.wakectl.data.remote.ssh.SshSecret
import dev.wakectl.presentation.components.CopperDropdownMenu
import dev.wakectl.presentation.components.BorderedPanel
import dev.wakectl.presentation.components.ConfigurationInput
import dev.wakectl.presentation.components.SectionDivider
import dev.wakectl.ui.theme.Copper
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.connectbot.terminal.ModifierManager
import org.connectbot.terminal.SelectionController
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.VTermKey

private class ConsoleModifiers : ModifierManager {
    var mask by mutableIntStateOf(0)
    override fun isShiftActive() = mask and 1 != 0
    override fun isAltActive() = mask and 2 != 0
    override fun isCtrlActive() = mask and 4 != 0
    override fun clearTransients() { mask = 0 }
}

@Composable
internal fun TerminalScreen(
    viewModel: TerminalViewModel,
    full: Boolean,
    setFull: (Boolean) -> Unit,
    catalog: DeviceCatalog,
    profilesEnabled: Boolean,
    addProfile: () -> Unit,
    editProfile: (ConnectionProfile) -> Unit,
) {
    val tabs by viewModel.state.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val tab = tabs.firstOrNull { it.id == selection }
    var chooseProfile by rememberSaveable { mutableStateOf(false) }
    var renamedId by rememberSaveable { mutableStateOf<String?>(null) }

    fun connect(profile: ConnectionProfile, newTab: Boolean = false) {
        val computer = catalog.computers.firstOrNull { it.id == profile.computerId } ?: return
        viewModel.open(profile.endpoint, newTab = newTab, computer = computer)
    }

    BackHandler(full) { setFull(false) }

    Column(
        Modifier.fillMaxSize().padding(if (full) 0.dp else Copper.Gap),
        verticalArrangement = Arrangement.spacedBy(Copper.RowGap),
    ) {
        if (tab == null) {
            LaunchedEffect(full) { if (full) setFull(false) }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("SSH PROFILES", Modifier.weight(1f), color = Copper.Accent, style = MaterialTheme.typography.titleMedium)
                ConsoleButton("ADD PROFILE", addProfile, profilesEnabled)
            }

            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                ConnectionProfileRows(catalog, ConnectionKind.SSH, editProfile) { connect(it) }
            }
        } else {
            if (!full) {
                val tabList = rememberLazyListState()

                LaunchedEffect(selection, tabs.size) {
                    val index = tabs.indexOfFirst { it.id == selection }
                    if (index >= 0 && tabList.layoutInfo.visibleItemsInfo.none { it.index == index })
                        tabList.scrollToItem(index)
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                    LazyRow(Modifier.weight(1f), state = tabList,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(tabs, key = { it.id }) { item ->
                            SessionTab(item, item.id == selection, { viewModel.selectTab(item.id) },
                                { renamedId = item.id }, { viewModel.closeTab(item.id) })
                        }
                    }
                    ConsoleButton("+", { chooseProfile = true }, onClickLabel = "New SSH tab")
                }
            }

            key(tab.id) {
                ConsoleSession(tab, viewModel, full, { setFull(!full) }, Modifier.weight(1f))
            }
        }
    }

    if (chooseProfile) ConsoleDialog("NEW SSH TAB", { chooseProfile = false }) {
        ConnectionProfileRows(catalog, ConnectionKind.SSH, {
            chooseProfile = false
            editProfile(it)
        }) {
            chooseProfile = false
            connect(it, newTab = true)
        }
        ConsoleButton("ADD PROFILE", { chooseProfile = false; addProfile() }, profilesEnabled)
    }

    val renamedTab = tabs.firstOrNull { it.id == renamedId }

    if (renamedTab != null) {
        var title by rememberSaveable(renamedTab.id) { mutableStateOf(renamedTab.title) }

        ConsoleDialog("RENAME TAB", { renamedId = null }) {
            ConfigurationInput("Tab name", title, { title = it }, null, true)
            ConsoleButton("SAVE", { viewModel.rename(renamedTab.id, title); renamedId = null })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionTab(tab: TerminalTab, selected: Boolean, select: () -> Unit, rename: () -> Unit, close: () -> Unit) {
    var menu by remember { mutableStateOf(false) }

    Box {
        Row(
            Modifier.widthIn(max = 168.dp).heightIn(min = Copper.Touch)
                .background(if (selected) Copper.Surface else Copper.Background, Copper.Shape)
                .border(Copper.Stroke, if (selected) Copper.Accent else Copper.Border, Copper.Shape)
                .combinedClickable(role = Role.Tab, onClick = select, onLongClick = { menu = true },
                    onLongClickLabel = "Tab options")
                .padding(horizontal = Copper.RowGap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Copper.RowGap),
        ) {
            Box(Modifier.size(6.dp).background(statusColor(tab.status), Copper.Shape))
            Text(tab.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (selected) Copper.Text else Copper.Muted, style = MaterialTheme.typography.labelMedium)
        }
        CopperDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            MenuAction("Rename tab", { menu = false; rename() })
            MenuAction("Close tab", { menu = false; close() })
        }
    }
}

@Composable
private fun MenuAction(label: String, action: () -> Unit, enabled: Boolean = true) {
    DropdownMenuItem(text = { Text(label, style = MaterialTheme.typography.bodySmall) },
        onClick = action, enabled = enabled)
}

private fun consoleTypeface(context: Context): Typeface =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching {
        val family = FontFamily.Builder(Font.Builder(context.resources, R.font.jetbrains_mono_regular).build()).build()
        Typeface.CustomFallbackBuilder(family).setSystemFallback("monospace").build()
    }.getOrDefault(Typeface.MONOSPACE) else Typeface.MONOSPACE

@Composable
private fun ConsoleSession(
    tab: TerminalTab, viewModel: TerminalViewModel, full: Boolean, toggleFull: () -> Unit,
    modifier: Modifier,
) {
    val runtime = viewModel.runtime(tab.id)
    val context = LocalContext.current
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    val preferences = viewModel.preferences
    val modifiers = remember { ConsoleModifiers() }
    val focus = remember { FocusRequester() }
    val font = remember(context) { consoleTypeface(context) }
    val connected = tab.status == SshStatus.CONNECTED

    var keys by remember { mutableStateOf(preferences.keys) }
    var editedFont by remember { mutableIntStateOf(preferences.fontSize) }
    var light by remember { mutableStateOf(preferences.light) }

    var overlay by remember { mutableStateOf<String?>(null) }
    var auth by remember(tab.status, tab.needsCredentials) { mutableStateOf(tab.needsCredentials) }
    var notice by remember { mutableStateOf<String?>(null) }
    var selectionController by remember { mutableStateOf<SelectionController?>(null) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }

    var hostMenu by remember { mutableStateOf(false) }
    var toolsMenu by remember { mutableStateOf(false) }
    var confirmPower by remember { mutableStateOf<HostPower?>(null) }

    val fg = if (light) Color(0xff263238) else Copper.Text
    val bg = if (light) Color(0xffece9e2) else Copper.Background

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            notice = try {
                withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("File unavailable")
                    stream.bufferedWriter().use { it.write(runtime.history.text()) }
                }
                "Transcript saved."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "Could not export transcript."
            }
        }
    }

    DisposableEffect(runtime) {
        runtime.attach()
        onDispose { runtime.detach() }
    }

    LaunchedEffect(tab.connectedAt) {
        if (tab.connectedAt != null) while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }

    LaunchedEffect(runtime, light) {
        runtime.emulator.applyColorScheme(if (light) LightPalette else CopperPalette, fg.toArgb(), bg.toArgb())
    }
    LaunchedEffect(runtime) { runtime.history.setLimit(preferences.historyKib) }

    fun paste() {
        if (!connected) return

        val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() ?: return

        if (text.length <= 64 * 1024) runtime.emulator.pasteText(text)
        else notice = "Clipboard text exceeds the 64 Ki-character paste limit."
    }

    fun zoom(delta: Int) {
        val size = (editedFont + delta).coerceIn(TerminalPreferences.FontSizeRange)
        editedFont = size
        preferences.fontSize = size
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!full) BorderedPanel(tab.computerName?.let { "SSH / $it" } ?: "SSH") {
            val actual = tab.address?.let { if (':' in it) "[$it]" else it }
            val elapsed = tab.connectedAt?.let { duration((now - it).coerceAtLeast(0) / 1000) }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${tab.profile.username}@${tab.profile.host}",
                        style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(tab.status.label, color = statusColor(tab.status), style = MaterialTheme.typography.labelSmall)
                }

                Box {
                    ConsoleButton("Host ▾", { hostMenu = true })
                    CopperDropdownMenu(expanded = hostMenu, onDismissRequest = { hostMenu = false }) {
                        MenuAction("Disconnect", { hostMenu = false; viewModel.stop(tab.id) },
                            enabled = tab.status != SshStatus.DISCONNECTED && !tab.powerPending)
                        MenuAction(if (tab.status == SshStatus.DISCONNECTED) "Connect" else "Reconnect",
                            { hostMenu = false; viewModel.connect(tab.id) }, enabled = !tab.powerPending)
                        SectionDivider()

                        for (action in HostPower.entries) MenuAction(action.label, {
                            hostMenu = false
                            confirmPower = action
                        }, enabled = connected && !tab.powerPending)
                    }
                }

                Box {
                    ConsoleButton("Tools ▾", { toolsMenu = true })
                    CopperDropdownMenu(expanded = toolsMenu, onDismissRequest = { toolsMenu = false }) {
                        for ((label, target) in listOf("Search" to "SEARCH", "Snippets" to "SNIPPETS",
                            "Settings" to "OPTIONS", "Key bar" to "KEYS")) {
                            MenuAction(label, { toolsMenu = false; overlay = target })
                        }

                        SectionDivider()
                        MenuAction("Copy selection", {
                            toolsMenu = false
                            selectionController?.copySelection()?.takeIf(String::isNotEmpty)?.let {
                                clipboard.setPrimaryClip(ClipData.newPlainText("Terminal selection", it))
                            }
                        }, enabled = selectionController?.isSelectionActive == true)
                        MenuAction("Paste", { toolsMenu = false; paste() }, enabled = connected)
                        MenuAction("Credentials", { toolsMenu = false; auth = true })
                        MenuAction("Export transcript", { toolsMenu = false; export.launch("wakectl-terminal.txt") })
                        SectionDivider()
                        MenuAction("Increase text size", { toolsMenu = false; zoom(1) }, enabled = editedFont < TerminalPreferences.FontSizeRange.last)
                        MenuAction("Decrease text size", { toolsMenu = false; zoom(-1) }, enabled = editedFont > TerminalPreferences.FontSizeRange.first)
                        MenuAction("Full screen", { toolsMenu = false; toggleFull() })
                    }
                }
            }

            Text(listOfNotNull(actual?.let { "$it:${tab.profile.port}" } ?: "Port ${tab.profile.port}",
                elapsed, tab.connectMillis?.let { "TCP $it ms" }).joinToString("  ·  "),
                color = Copper.Muted, style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        tab.message?.let { message ->
            if (!full || !connected) Text(message, color = statusColor(tab.status), style = MaterialTheme.typography.bodySmall)
        }
        tab.powerMessage?.let { Text(it, color = Copper.Info, style = MaterialTheme.typography.bodySmall) }
        notice?.let { Text(it, color = Copper.Info, style = MaterialTheme.typography.bodySmall) }

        Box(Modifier.weight(1f).fillMaxWidth().background(bg).border(Copper.Stroke, Copper.Border)) {
            key(editedFont) {
                Terminal(
                    terminalEmulator = runtime.emulator,
                    modifier = Modifier.fillMaxSize().padding(if (full) 2.dp else 8.dp),
                    typeface = font, initialFontSize = editedFont.sp, minFontSize = TerminalPreferences.FontSizeRange.first.sp,
                    maxFontSize = TerminalPreferences.FontSizeRange.last.sp,
                    backgroundColor = bg, foregroundColor = fg, selectionBackgroundColor = Copper.Accent,
                    selectionForegroundColor = Copper.Background, keyboardEnabled = connected,
                    showSoftKeyboard = connected, focusRequester = focus, modifierManager = modifiers,
                    onSelectionControllerAvailable = { selectionController = it },
                    onPasteRequest = ::paste,
                )
            }

            if (full) Row(Modifier.align(Alignment.TopEnd).background(Copper.Surface),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                ZoomControls(editedFont, ::zoom)
                ConsoleButton("EXIT FULL SCREEN", toggleFull)
            }
        }

        if (!full && connected) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ConsoleButton("⌨", { focus.requestFocus(); keyboard?.show() }, onClickLabel = "Show keyboard")
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (label in keys) {
                    val flag = when (label) { "SHIFT" -> 1; "ALT" -> 2; "CTRL" -> 4; else -> 0 }
                    ConsoleButton(label, {
                        if (flag != 0) modifiers.mask = modifiers.mask xor flag
                        else {
                            val mask = modifiers.mask
                            modifiers.clearTransients()
                            val keyCode = vtermKey(label)

                            if (keyCode != null) runtime.emulator.dispatchKey(mask, keyCode)
                            else runtime.emulator.dispatchCharacter(mask, label.single().code)
                        }
                    }, active = flag != 0 && modifiers.mask and flag != 0)
                }
            }
        }
    }

    confirmPower?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmPower = null },
            title = { Text("${action.label} ${tab.computerName ?: tab.profile.host}?") },
            text = { Text("Active sessions on this host may be interrupted.") },
            confirmButton = {
                TextButton(enabled = connected && !tab.powerPending,
                    onClick = { confirmPower = null; viewModel.power(tab.id, action) }) {
                    Text(action.label, color = Copper.Error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmPower = null }) { Text("Cancel") } },
            shape = Copper.Shape,
        )
    }

    val fingerprint = tab.hostKey

    if (fingerprint != null) {
        var proof by remember(fingerprint.presented) { mutableStateOf("") }

        ConsoleDialog("VERIFY HOST KEY", { viewModel.stop(tab.id) }) {
            Text("Find the SSH host key fingerprint on the PC and paste it here.", color = Copper.Text)
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    fingerprint.expected?.let { Text("Saved $it", color = Copper.Warning) }
                    Text("Presented ${fingerprint.presented}", color = Copper.Info)
                }
            }
            ConfigurationInput("Fingerprint from the PC", proof, { proof = it }, null, true)
            ConsoleButton("TRUST AND CONNECT", {
                viewModel.trustKey(tab.id, proof)
            }, enabled = proof.trim() == fingerprint.presented)
        }
    } else if (auth) {
        CredentialsDialog(
            onDismiss = { auth = false },
            connect = { secret, remember -> auth = false; viewModel.authenticate(tab.id, secret, remember) },
        )
    }

    when (overlay) {
        "OPTIONS" -> TerminalOptions(tab, preferences, { overlay = null }) { fontSize, theme, kib, alive, retry ->
            editedFont = fontSize
            light = theme
            runtime.history.setLimit(kib)
            viewModel.options(tab.id, alive, retry)
            overlay = null
        }
        "KEYS" -> KeySettings(keys, { overlay = null }) {
            keys = it
            preferences.keys = it
            overlay = null
        }
        "SNIPPETS" -> SnippetPanel(preferences, connected, { overlay = null }) { command, run ->
            runtime.emulator.pasteText(command)
            if (run) runtime.emulator.dispatchKey(0, VTermKey.ENTER)
            overlay = null
        }
        "SEARCH" -> HistorySearch(runtime.history, { overlay = null })
    }
}

@Composable
private fun ZoomControls(size: Int, zoom: (Int) -> Unit) {
    ConsoleButton("A−", { zoom(-1) }, enabled = size > TerminalPreferences.FontSizeRange.first)
    Text("Base $size sp", color = Copper.Info, style = MaterialTheme.typography.labelSmall)
    ConsoleButton("A+", { zoom(1) }, enabled = size < TerminalPreferences.FontSizeRange.last)
}

private val CopperPalette = listOf(
    0x15191C, 0xD47777, 0xA3BE8C, 0xE5C07B, 0x83A3C6, 0xB3A1CE, 0x83B8C6, 0xD7DAD8,
    0x697980, 0xED9191, 0xBDDB9F, 0xF5D694, 0xA0BEEC, 0xD3B7EB, 0xA2D8DF, 0xF3F4F2,
).map { it or (0xff shl 24) }.toIntArray()

private val LightPalette = listOf(
    0x14191E, 0xA52B39, 0x36672E, 0x805810, 0x304D88, 0x6B3F87, 0x17646A, 0x55595A,
    0x575F65, 0xAD3043, 0x3D742E, 0x855312, 0x3052A1, 0x724090, 0x1B6974, 0x373D3F,
).map { it or (0xff shl 24) }.toIntArray()

private fun vtermKey(label: String): Int? = when (label) {
    "ESC" -> VTermKey.ESCAPE
    "TAB" -> VTermKey.TAB
    "↑" -> VTermKey.UP
    "↓" -> VTermKey.DOWN
    "←" -> VTermKey.LEFT
    "→" -> VTermKey.RIGHT
    "HOME" -> VTermKey.HOME
    "END" -> VTermKey.END
    "PGUP" -> VTermKey.PAGEUP
    "PGDN" -> VTermKey.PAGEDOWN
    else -> label.removePrefix("F").toIntOrNull()?.let { VTermKey.FUNCTION_1 + it - 1 }
}

private fun duration(total: Long) =
    String.format(Locale.ROOT, "%02d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)

private fun statusColor(status: SshStatus) = when (status) {
    SshStatus.CONNECTED -> Copper.Success
    SshStatus.LOST, SshStatus.AUTH_FAILED -> Copper.Error
    SshStatus.DISCONNECTED -> Copper.Muted
    else -> Copper.Warning
}

@Composable
internal fun ConsoleButton(
    label: String, click: () -> Unit, enabled: Boolean = true, active: Boolean = false, color: Color = Copper.Text,
    onClickLabel: String? = null,
) {
    Box(Modifier.heightIn(min = 40.dp).background(if (active) Copper.Accent.copy(alpha = 0.14f) else Copper.Surface, Copper.Shape)
        .border(Copper.Stroke, if (active) Copper.Accent else Copper.Border, Copper.Shape)
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = onClickLabel, onClick = click).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = if (enabled) color else Copper.Muted, style = MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ConsoleDialog(title: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = dismiss) {
        Surface(color = Copper.Background, shape = Copper.Shape) {
            Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState()).padding(6.dp)) {
                BorderedPanel(title) { content() }
                Spacer(Modifier.height(6.dp))
                ConsoleButton("CLOSE", dismiss)
            }
        }
    }
}

@Composable
private fun CredentialsDialog(onDismiss: () -> Unit, connect: (SshSecret, Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var password by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var key by remember { mutableStateOf<ByteArray?>(null) }
    var publicKey by remember { mutableStateOf<String?>(null) }

    var keyMode by remember { mutableStateOf(false) }
    var save by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun setKey(bytes: ByteArray) {
        key?.fill(0)
        key = bytes
    }

    val currentKey by rememberUpdatedState(key)

    DisposableEffect(Unit) { onDispose { currentKey?.fill(0) } }

    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                val file = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val result = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(4096)

                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            require(result.size() + count <= 64 * 1024)

                            result.write(buffer, 0, count)
                        }

                        result.toByteArray().takeIf { it.isNotEmpty() }
                    } ?: error("Empty key")
                }
                setKey(file)
                publicKey = null
                notice = "Private key loaded."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = "Could not read the private key file."
            } finally { busy = false }
        }
    }

    ConsoleDialog("SSH AUTHENTICATION", onDismiss) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ConsoleButton("PASSWORD", { keyMode = false }, active = !keyMode)
            ConsoleButton("PRIVATE KEY", { keyMode = true }, active = keyMode)
        }

        if (keyMode) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ConsoleButton("IMPORT KEY", { import.launch(arrayOf("*/*")) }, enabled = !busy)
                ConsoleButton("GENERATE KEY", {
                    scope.launch {
                        busy = true
                        try {
                            val (private, public) = withContext(Dispatchers.IO) { SshConnection.generateKey() }
                            setKey(private)
                            publicKey = public
                            notice = "Add the public key to the user's authorized_keys on the PC."
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            notice = "Key generation failed."
                        } finally { busy = false }
                    }
                }, enabled = !busy)
            }

            publicKey?.let { public ->
                ConsoleButton("COPY PUBLIC KEY", {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("SSH public key", public))
                })
            }
            ConfigurationInput("Key passphrase", passphrase, { passphrase = it }, null, !busy,
                KeyboardType.Password, PasswordVisualTransformation())
        } else {
            ConfigurationInput("Password", password, { password = it }, null, !busy,
                KeyboardType.Password, PasswordVisualTransformation())
        }

        notice?.let { Text(it, color = Copper.Info) }
        ConsoleButton(if (save) "REMEMBER · ON" else "REMEMBER · OFF", { save = !save }, active = save)
        ConsoleButton("CONNECT", {
            connect(if (keyMode) SshSecret(privateKey = key?.copyOf(), passphrase = passphrase)
                else SshSecret(password = password), save)
        }, enabled = !busy && (if (keyMode) key != null else password.isNotEmpty()))
    }
}

@Composable
private fun TerminalOptions(
    tab: TerminalTab, preferences: TerminalPreferences, dismiss: () -> Unit,
    apply: (Int, Boolean, Int, Int, Boolean) -> Unit,
) {
    var font by remember { mutableStateOf(preferences.fontSize.toString()) }
    var history by remember { mutableStateOf(preferences.historyKib.toString()) }
    var keepalive by remember { mutableStateOf(tab.keepalive.toString()) }
    var retry by remember { mutableStateOf(tab.autoReconnect) }
    var light by remember { mutableStateOf(preferences.light) }
    val fontRange = TerminalPreferences.FontSizeRange

    ConsoleDialog("TERMINAL OPTIONS", dismiss) {
        ConfigurationInput("Font size (${fontRange.first}–${fontRange.last} sp)", font, { font = it }, null, true, KeyboardType.Number)
        ConfigurationInput("Search/export history (64–4096 KiB)", history, { history = it }, null, true, KeyboardType.Number)
        ConfigurationInput("Keepalive seconds on next connection (0–300)", keepalive, { keepalive = it }, null, true, KeyboardType.Number)
        ConsoleButton(if (retry) "AUTO RECONNECT · ON" else "AUTO RECONNECT · OFF", { retry = !retry }, active = retry)
        ConsoleButton(if (light) "SCHEME · LIGHT" else "SCHEME · COLD COPPER", { light = !light })
        ConsoleButton("SAVE", {
            val size = font.toInt()
            val kib = history.toInt()
            preferences.fontSize = size
            preferences.light = light
            preferences.historyKib = kib
            preferences.keepalive = keepalive.toInt()
            preferences.autoReconnect = retry
            apply(size, light, kib, preferences.keepalive, retry)
        }, enabled = font.toIntOrNull() in fontRange && history.toIntOrNull() in 64..4096 && keepalive.toIntOrNull() in 0..300)
    }
}

@Composable
private fun KeySettings(initial: List<String>, dismiss: () -> Unit, save: (List<String>) -> Unit) {
    var keys by remember { mutableStateOf(initial) }

    ConsoleDialog("SPECIAL KEYS", dismiss) {
        ConsoleButton("SAVE", { save(keys) })
        ConsoleButton("RESET", { keys = TerminalPreferences.DefaultKeys })

        for (label in keys + TerminalPreferences.DefaultKeys.filterNot { it in keys }) {
            val index = keys.indexOf(label)

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ConsoleButton(if (index < 0) "$label · SHOW" else "$label · HIDE", {
                    keys = if (index < 0) keys + label else keys - label
                })

                if (index > 0) ConsoleButton("↑", {
                    keys = keys.toMutableList().apply { add(index - 1, removeAt(index)) }
                })

                if (index >= 0 && index < keys.lastIndex) ConsoleButton("↓", {
                    keys = keys.toMutableList().apply { add(index + 1, removeAt(index)) }
                })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SnippetPanel(
    preferences: TerminalPreferences, connected: Boolean, dismiss: () -> Unit, send: (String, Boolean) -> Unit,
) {
    var items by remember { mutableStateOf(preferences.snippets) }
    var edit by remember { mutableIntStateOf(-2) }
    var confirm by remember { mutableStateOf<Snippet?>(null) }
    var draft by remember { mutableStateOf(Snippet("", "")) }
    fun update(next: List<Snippet>) {
        items = next
        preferences.snippets = next
    }
    ModalBottomSheet(onDismissRequest = dismiss, shape = Copper.Shape, containerColor = Copper.Background,
        tonalElevation = 0.dp, dragHandle = null) {
        Column(Modifier.fillMaxWidth().heightIn(max = 510.dp).verticalScroll(rememberScrollState()).padding(8.dp)) {
            BorderedPanel("SNIPPETS") {
                val pending = confirm
                if (pending != null) {
                    Text("Send this command and Enter to the active terminal?", color = Copper.Warning)
                    SelectionContainer { Text(pending.command) }
                    ConsoleButton("CONFIRM RUN", { send(pending.command, true) }, enabled = connected)
                    ConsoleButton("CANCEL", { confirm = null })
                } else if (edit != -2) {
                    ConfigurationInput("Title", draft.title, { draft = draft.copy(title = it) }, null, true)
                    ConfigurationInput("Command", draft.command, { draft = draft.copy(command = it) }, null, true)
                    ConsoleButton("SAVE", {
                        val selected = edit
                        update(if (selected < 0) items + draft else items.toMutableList().apply { set(selected, draft) })
                        edit = -2
                    }, enabled = draft.title.isNotBlank() && draft.command.isNotBlank() &&
                        draft.command.none { it.isISOControl() })
                } else {
                    Text("Insert a command into the terminal. Press Enter there to run it.", color = Copper.Muted)
                    ConsoleButton("NEW SNIPPET", { draft = Snippet("", ""); edit = -1 })
                    items.forEachIndexed { index, snippet ->
                        Text(snippet.title, color = Copper.Info)
                        SelectionContainer { Text(snippet.command, style = MaterialTheme.typography.bodySmall) }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            ConsoleButton("INSERT", { send(snippet.command, false) }, enabled = connected)
                            ConsoleButton("RUN", { confirm = snippet }, enabled = connected)
                            ConsoleButton("EDIT", { draft = snippet; edit = index })
                            ConsoleButton("DELETE", { update(items.filterIndexed { i, _ -> i != index }) }, color = Copper.Warning)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistorySearch(history: TerminalHistory, dismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(query) {
        results = if (query.isBlank()) emptyList() else withContext(Dispatchers.Default) {
            history.text().lineSequence().mapNotNull { line ->
                val match = line.indexOf(query, ignoreCase = true)
                if (match < 0) null else line.substring((match - 80).coerceAtLeast(0),
                    (match + query.length.coerceAtMost(240) + 80).coerceAtMost(line.length))
            }.take(200).toList()
        }
    }

    ConsoleDialog("SEARCH TRANSCRIPT", dismiss) {
        ConfigurationInput("Find text", query, { query = it }, null, true)
        if (query.isNotBlank() && results.isEmpty()) Text("No matches", color = Copper.Muted)
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                results.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
