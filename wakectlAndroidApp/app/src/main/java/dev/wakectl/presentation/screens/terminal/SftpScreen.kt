package dev.wakectl.presentation.screens.terminal

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.wakectl.data.remote.ConnectionKind
import dev.wakectl.data.remote.ConnectionProfile
import dev.wakectl.data.remote.DeviceCatalog
import dev.wakectl.data.remote.ssh.RemoteFile
import dev.wakectl.data.remote.ssh.sftpZipFolderName
import dev.wakectl.presentation.screens.access.ConnectionProfileRows
import dev.wakectl.presentation.components.BorderedPanel
import dev.wakectl.ui.theme.Copper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun SftpScreen(
    viewModel: TerminalViewModel,
    openTerminal: () -> Unit,
    catalog: DeviceCatalog,
    profilesEnabled: Boolean,
    addProfile: () -> Unit,
    editProfile: (ConnectionProfile) -> Unit,
) {
    val context = LocalContext.current
    val tabs by viewModel.state.collectAsStateWithLifecycle()
    val selected by viewModel.selection.collectAsStateWithLifecycle()
    val chosen by viewModel.fileTab.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val sessions = tabs.filter { it.status == SshStatus.CONNECTED }
    val current = tabs.firstOrNull { it.id == chosen }

    val first = sessions.firstOrNull { it.id == selected } ?: sessions.firstOrNull()

    var pendingFolder by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    val saveZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val request = pendingFolder
        pendingFolder = null
        if (request != null && uri != null) {
            val (tabId, path) = request
            viewModel.downloadFolder(tabId, path, context.contentResolver, uri)
        }
    }

    var showProfiles by rememberSaveable { mutableStateOf(false) }
    fun connect(profile: ConnectionProfile) {
        val computer = catalog.computers.firstOrNull { it.id == profile.computerId } ?: return
        viewModel.open(profile.endpoint, computer = computer)?.let(viewModel::openFiles)
    }

    LaunchedEffect(chosen, current?.status, first?.id) {
        if (chosen == null && first != null) viewModel.openFiles(first.id)
        else if (current?.status == SshStatus.CONNECTED) viewModel.openFiles(current.id)
    }

    Column(Modifier.fillMaxSize().padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
            Text("SFTP PROFILES", Modifier.weight(1f), color = Copper.Accent, style = MaterialTheme.typography.titleMedium)

            if (current != null || sessions.isNotEmpty())
                ConsoleButton("PROFILES", { showProfiles = true })

            ConsoleButton("ADD PROFILE", addProfile, profilesEnabled)
        }

        if (sessions.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (session in sessions) {
                    ConsoleButton(session.computerName ?: session.title, { viewModel.openFiles(session.id) },
                        active = chosen == session.id)
                }
            }
        }

        if (current != null) {
            BorderedPanel("SFTP / ${current.computerName ?: current.title}") {
                Text("${current.profile.username}@${current.profile.host} · ${current.status.label}", color = Copper.Muted)
                if (current.status != SshStatus.CONNECTED) {
                    current.message?.let { Text(it, color = Copper.Warning) }
                    ConsoleButton("OPEN SSH", { viewModel.selectTab(current.id); openTerminal() })
                }
            }
            if (files != null && files?.tabId == chosen && current.status == SshStatus.CONNECTED) {
                val browser = files ?: return@Column
                key(browser.tabId) {
                    SftpBrowser(browser, viewModel, Modifier.weight(1f)) { path ->
                        pendingFolder = browser.tabId to path
                        saveZip.launch("${sftpZipFolderName(path)}.zip")
                    }
                }
            }
        } else if (sessions.isEmpty()) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                ConnectionProfileRows(catalog, ConnectionKind.SFTP, editProfile, ::connect)
                ConsoleButton("OPEN SSH", openTerminal)
            }
        }
    }

    if (showProfiles) ConsoleDialog("SFTP PROFILES", { showProfiles = false }) {
        ConnectionProfileRows(catalog, ConnectionKind.SFTP, {
            showProfiles = false
            editProfile(it)
        }) {
            showProfiles = false
            connect(it)
        }
    }
}

@Composable
private fun SftpBrowser(
    files: FileBrowser, viewModel: TerminalViewModel, modifier: Modifier, downloadFolder: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var typedPath by rememberSaveable(files.path) { mutableStateOf(files.path) }
    var opening by remember { mutableStateOf(false) }
    var pathError by remember(files.path) { mutableStateOf<String?>(null) }
    val editable = !files.busy && !opening

    val target = when {
        typedPath.isEmpty() -> ""
        typedPath.startsWith('/') -> typedPath
        else -> files.path.trimEnd('/') + "/" + typedPath
    }

    val parent = target.substringBeforeLast('/', "").ifEmpty { "/" }
    val prefix = target.substringAfterLast('/')
    val showSuggestions = editable && target.isNotEmpty() && target != files.path && '\u0000' !in target
    var otherFiles by remember(parent, files.path) { mutableStateOf(emptyList<RemoteFile>()) }

    LaunchedEffect(parent, showSuggestions) {
        if (showSuggestions && parent != files.path) {
            delay(300)
            otherFiles = try {
                viewModel.suggestFiles(files.tabId, parent)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    val suggestions = if (showSuggestions) {
        (if (parent == files.path) files.files else otherFiles)
            .asSequence().filter { it.name.startsWith(prefix) }.take(5).toList()
    } else emptyList()

    var pending by rememberSaveable(files.tabId) { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val path = pending
        pending = null
        if (path != null && uri != null) viewModel.download(files.tabId, path, context.contentResolver, uri)
    }

    fun downloadFile(path: String, name: String) {
        pending = path
        save.launch(name)
    }

    fun openPath() {
        if (!editable || target.isEmpty()) return
        if ('\u0000' in target) {
            pathError = "Enter a valid remote path."
            return
        }

        opening = true
        pathError = null
        scope.launch {
            try {
                val resolved = viewModel.inspectPath(files.tabId, target)
                if (resolved.directory) viewModel.listFiles(files.tabId, resolved.path)
                else downloadFile(resolved.path, resolved.path.substringAfterLast('/'))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pathError = e.localizedMessage ?: "Could not open remote path."
            } finally {
                opening = false
            }
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BorderedPanel("SFTP") {
            Row(horizontalArrangement = Arrangement.spacedBy(Copper.RowGap), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    typedPath, {
                        typedPath = it
                        pathError = null
                    }, modifier = Modifier.weight(1f), enabled = editable, singleLine = true,
                    label = { Text("Remote path") }, shape = Copper.Shape,
                    textStyle = MaterialTheme.typography.bodySmall, isError = pathError != null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { openPath() }),
                )
                ConsoleButton(if (opening) "OPENING…" else "OPEN", ::openPath, enabled = editable && target.isNotEmpty())
            }

            if (suggestions.isNotEmpty()) {
                Column(Modifier.heightIn(max = 112.dp).verticalScroll(rememberScrollState())) {
                    for (file in suggestions) {
                        Text(if (file.directory) file.name + "/" else file.name,
                            Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                typedPath = parent.trimEnd('/') + "/" + file.name + if (file.directory) "/" else ""
                                pathError = null
                            }.padding(vertical = Copper.RowGap),
                            color = if (file.directory) Copper.Info else Copper.Text,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            pathError?.let { Text(it, color = Copper.Error, style = MaterialTheme.typography.bodySmall) }
            files.message?.let { Text(it, color = Copper.Info) }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ConsoleButton("UP", {
                    viewModel.listFiles(files.tabId, files.path.substringBeforeLast('/', "").ifEmpty { "/" })
                }, enabled = editable && files.path != "/")
                ConsoleButton("REFRESH", { viewModel.listFiles(files.tabId, files.path) }, enabled = editable)
                ConsoleButton("DOWNLOAD ZIP", { downloadFolder(files.path) }, enabled = editable)
            }
        }

        if (files.busy && files.message == null) Text("Reading directory…", color = Copper.Muted)

        if (!files.busy && files.files.any { !it.directory }) {
            Text("Tap a file to choose where to save it on this phone.",
                color = Copper.Muted, style = MaterialTheme.typography.bodySmall)
        }

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            items(files.files, key = { it.name }) { file ->
                val path = files.path.trimEnd('/') + "/" + file.name

                Row(Modifier.fillMaxWidth().clickable(enabled = editable, role = Role.Button,
                    onClickLabel = if (file.directory) "Open directory" else "Download file") {
                    if (file.directory) viewModel.listFiles(files.tabId, path)
                    else downloadFile(path, file.name)
                }.padding(7.dp)) {
                    Text(file.name, Modifier.weight(1f), color = if (file.directory) Copper.Info else Copper.Text,
                        style = MaterialTheme.typography.bodySmall)

                    if (file.directory) ConsoleButton("↓", { downloadFolder(path) }, enabled = editable,
                        onClickLabel = "Download folder as ZIP")
                    else Text("${file.size} B", color = Copper.Muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
