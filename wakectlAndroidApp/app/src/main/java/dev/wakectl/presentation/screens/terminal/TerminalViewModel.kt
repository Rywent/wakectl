package dev.wakectl.presentation.screens.terminal

import android.content.ContentResolver
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.wakectl.data.local.SshVault
import dev.wakectl.data.remote.SshProfile
import dev.wakectl.data.remote.Computer
import dev.wakectl.data.remote.DeviceCatalog
import dev.wakectl.data.remote.ssh.*
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.selects.select
import org.connectbot.terminal.TerminalEmulatorFactory

internal enum class SshStatus(val label: String) {
    DISCONNECTED("DISCONNECTED"), CONNECTING("CONNECTING"), AUTHENTICATING("AUTHENTICATING"),
    CONNECTED("CONNECTED"), RECONNECTING("RECONNECTING"), LOST("CONNECTION LOST"),
    AUTH_FAILED("AUTHENTICATION FAILED"), HOST_KEY("VERIFY HOST KEY"),
}

internal data class TerminalTab(
    val id: String,
    val profile: SshProfile,
    val title: String = profile.host,
    val computerId: String? = null,
    val computerName: String? = null,
    val status: SshStatus = SshStatus.DISCONNECTED,
    val address: String? = null,
    val connectMillis: Long? = null,
    val connectedAt: Long? = null,
    val hostKey: SshHostKey? = null,
    val needsCredentials: Boolean = false,
    val message: String? = null,
    val keepalive: Int = 30,
    val autoReconnect: Boolean = false,
    val powerPending: Boolean = false,
    val powerMessage: String? = null,
)

internal data class FileBrowser(
    val tabId: String,
    val path: String = ".",
    val files: List<RemoteFile> = emptyList(),
    val busy: Boolean = true,
    val message: String? = null,
)

internal data class SshComputerCheck(val localAddress: String?)

internal class TerminalRuntime(
    onInput: (ByteArray) -> Unit,
    onResize: (PtySize) -> Unit,
) {
    private var views = 0
    private var disposed = false
    val history = TerminalHistory()
    val emulator = TerminalEmulatorFactory.create(
        onKeyboardInput = onInput,
        onResize = { onResize(PtySize(it.rows, it.columns, it.widthPixels, it.heightPixels)) },
    )

    @Synchronized fun output(bytes: ByteArray, size: Int) {
        if (disposed) return

        history.append(bytes, size)
        emulator.writeInput(bytes, 0, size)
    }

    @Synchronized fun attach() { views++ }

    @Synchronized fun detach() {
        views--
        if (disposed && views == 0) emulator.close()
    }

    @Synchronized fun dispose() {
        disposed = true
        if (views == 0) emulator.close()
    }
}

@HiltViewModel
internal class TerminalViewModel @Inject constructor(
    private val vault: SshVault,
    val preferences: TerminalPreferences,
) : ViewModel() {
    private data class Run(
        val connection: SshConnection,
        val keys: Channel<ByteArray> = Channel(128),
        val sizes: Channel<PtySize> = Channel(Channel.CONFLATED),
        var job: Job? = null,
    )
    private data class Entry(
        val runtime: TerminalRuntime,
        var size: PtySize = PtySize(24, 80, 0, 0),
        var run: Run? = null,
        var secret: SshSecret? = null,
        var retries: Int = 0,
        var loading: Job? = null,
        var powerJob: Job? = null,
    )

    private val entries = mutableMapOf<String, Entry>()
    private val tabs = MutableStateFlow<List<TerminalTab>>(emptyList())
    val state = tabs.asStateFlow()

    private val selected = MutableStateFlow<String?>(null)
    val selection = selected.asStateFlow()

    private val browsers = MutableStateFlow<Map<String, FileBrowser>>(emptyMap())
    private val fileSelection = MutableStateFlow<String?>(null)
    val fileTab = fileSelection.asStateFlow()
    val files = combine(browsers, fileSelection) { all, id -> all[id] }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val fileJobs = mutableMapOf<String, Job>()

    fun runtime(id: String) = entries.getValue(id).runtime

    fun open(profile: SshProfile, newTab: Boolean = false, computer: Computer? = null): String? {
        val normalized = profile.normalized()
        if (normalized.address("ssh") == null) return null

        val existing = tabs.value.firstOrNull { it.profile == normalized && it.computerId == computer?.id }
        if (!newTab && existing != null) {
            selectTab(existing.id)
            if (existing.status == SshStatus.DISCONNECTED) connect(existing.id)

            if (computer != null && existing.computerName != computer.name)
                update(existing.id) { it.copy(computerName = computer.name) }

            return existing.id
        }

        val id = UUID.randomUUID().toString()
        val runtime = TerminalRuntime(
            onInput = { bytes ->
                val run = entries[id]?.run
                if (tab(id)?.status == SshStatus.CONNECTED && run != null && !run.keys.trySend(bytes).isSuccess) {
                    stop(id, SshStatus.LOST, "SSH input queue is full. Reconnect to continue.")
                }
            },
            onResize = { size ->
                entries[id]?.let { entry ->
                    entry.size = size
                    entry.run?.sizes?.trySend(size)
                }
            },
        )

        entries[id] = Entry(runtime)
        tabs.update {
            it + TerminalTab(id, normalized, title = computer?.name ?: normalized.host,
                computerId = computer?.id, computerName = computer?.name, keepalive = preferences.keepalive,
                autoReconnect = preferences.autoReconnect)
        }

        selectTab(id)
        connect(id)

        return id
    }

    fun openComputer(computer: Computer, files: Boolean = false): Boolean {
        val profile = computer.ssh ?: return false
        val id = open(profile, computer = computer) ?: return false
        if (files) openFiles(id)

        return true
    }

    fun syncComputers(catalog: DeviceCatalog) {
        val byId = catalog.computers.associateBy { it.id }
        val profiles = catalog.connectionProfiles.groupBy { it.computerId }

        for (tab in tabs.value) {
            val id = tab.computerId ?: continue
            val computer = byId[id]

            if (computer == null || profiles[id].orEmpty().none { it.endpoint.normalized() == tab.profile }) {
                closeTab(tab.id)
            } else if (tab.computerName != computer.name) {
                update(tab.id) { it.copy(computerName = computer.name,
                    title = if (it.title == it.computerName) computer.name else it.title) }
            }
        }
    }

    suspend fun checkComputer(computer: Computer): SshComputerCheck {
        val connection = activeEntry(computer)?.run?.connection
        return if (connection != null) runInterruptible(Dispatchers.IO) {
            SshComputerCheck(connection.localIpv4(computer.mac, computer.localIp))
        } else withSavedConnection(computer) {
            SshComputerCheck(localIpv4(computer.mac, computer.localIp))
        }
    }

    suspend fun powerComputer(computer: Computer, action: HostPower): PowerResult {
        val entry = activeEntry(computer)
        val run = entry?.run ?: return withSavedConnection(computer) { secret -> power(action, secret.password) }

        val password = entry.secret?.password.orEmpty()

        return runInterruptible(Dispatchers.IO) { run.connection.power(action, password) }
    }

    private fun activeEntry(computer: Computer): Entry? = tabs.value.firstOrNull {
        it.computerId == computer.id && it.profile == computer.ssh?.normalized() && it.status == SshStatus.CONNECTED
    }?.let { entries[it.id] }

    private suspend fun <T> withSavedConnection(computer: Computer, block: SshConnection.(SshSecret) -> T): T {
        val profile = computer.ssh?.normalized() ?: throw IOException("SSH profile missing.")
        return runInterruptible(Dispatchers.IO) {
            val fingerprint = vault.fingerprint(profile) ?: throw IOException("Verify the host in Terminal first.")
            val secret = vault.read(profile) ?: throw IOException("Save SSH credentials in Terminal first.")
            val connection = SshConnection(profile, fingerprint, preferences.keepalive)

            try {
                connection.connect(secret) { }
                connection.block(secret)
            } finally {
                connection.dispose()
                secret.privateKey?.fill(0)
            }
        }
    }

    fun selectTab(id: String) {
        if (id == selected.value || id !in entries) return

        selected.value = id
    }

    fun rename(id: String, title: String) = update(id) { it.copy(title = title.trim().take(40).ifBlank { it.profile.host }) }

    fun options(id: String, keepalive: Int, reconnect: Boolean) =
        update(id) { it.copy(keepalive = keepalive.coerceIn(0, 300), autoReconnect = reconnect) }

    fun connect(id: String) {
        val entry = entries[id] ?: return
        val tab = tab(id) ?: return
        stop(id)
        update(id) { it.copy(powerMessage = null) }
        entry.retries = 0

        if (entry.secret != null) {
            start(id)
            return
        }

        entry.loading = viewModelScope.launch {
            try {
                entry.secret = withContext(Dispatchers.IO) { vault.read(tab.profile) }
                if (entry.secret == null) update(id) { it.copy(needsCredentials = true) }
                else start(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                update(id) { it.copy(needsCredentials = true, message = "Saved credentials could not be opened.") }
            }
        }
    }

    fun authenticate(id: String, secret: SshSecret, remember: Boolean) {
        val entry = entries[id] ?: return
        val profile = tab(id)?.profile ?: return
        stop(id)
        entry.secret?.privateKey?.fill(0)
        entry.secret = secret
        entry.retries = 0

        entry.loading = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { vault.save(profile, secret.takeIf { remember }) }
                start(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                update(id) { it.copy(needsCredentials = true, message = "Could not update encrypted credentials.") }
            }
        }
    }

    fun trustKey(id: String, verified: String) {
        val snapshot = tab(id) ?: return
        val key = snapshot.hostKey ?: return
        if (verified.trim() != key.presented) return

        val entry = entries[id] ?: return
        entry.loading?.cancel()

        entry.loading = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { vault.trust(snapshot.profile, key.expected, key.presented) }
                if (tab(id)?.hostKey === key) start(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                update(id) { it.copy(message = e.message) }
            }
        }
    }

    private fun start(id: String, retry: Boolean = false) {
        val entry = entries[id] ?: return
        val snapshot = tab(id) ?: return
        val secret = entry.secret ?: return

        val run = Run(SshConnection(snapshot.profile, vault.fingerprint(snapshot.profile), snapshot.keepalive))
        entry.run = run
        update(id) {
            it.copy(status = if (retry) SshStatus.RECONNECTING else SshStatus.CONNECTING, connectedAt = null,
                hostKey = null, address = null, connectMillis = null, message = null, needsCredentials = false)
        }
        viewModelScope.launch {
            val pty = entry.size
            try {
                withContext(Dispatchers.IO) {
                    run.connection.connect(secret) {
                        viewModelScope.launch {
                            if (entry.run === run && tab(id)?.status != SshStatus.CONNECTED)
                                update(id) { it.copy(status = SshStatus.AUTHENTICATING, address = run.connection.address) }
                        }
                    }
                    coroutineScope {
                        val writer = launch(start = CoroutineStart.LAZY) {
                            try {
                                while (isActive) {
                                    select<Unit> {
                                        run.keys.onReceive { run.connection.send(it) }
                                        run.sizes.onReceive { run.connection.resize(it) }
                                    }
                                }
                            } finally {
                                run.connection.close()
                            }
                        }

                        try {
                            val exit = run.connection.runShell(pty, {
                                writer.start()
                                viewModelScope.launch {
                                    if (entry.run === run) {
                                        entry.retries = 0
                                        update(id) { it.copy(status = SshStatus.CONNECTED,
                                            address = run.connection.address, connectMillis = run.connection.connectMillis,
                                            connectedAt = SystemClock.elapsedRealtime()) }
                                    }
                                }
                            }, entry.runtime::output)
                            if (exit < 0) throw IOException("The network connection closed.")

                            exit
                        } finally {
                            // Close the socket first so cancellation unblocks a pending SSH read or write.
                            run.connection.close()
                            writer.cancel()
                        }
                    }
                }

                if (entry.run === run) update(id) {
                    it.copy(status = SshStatus.DISCONNECTED, connectedAt = null, message = "Remote shell exited.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (entry.run === run) handleFailure(id, entry, run, e)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { run.connection.dispose() }
                if (entry.run === run) entry.run = null
            }
        }.also { run.job = it }
    }

    private suspend fun handleFailure(id: String, entry: Entry, run: Run, error: Exception) {
        val status = when (error) {
            is SshHostKey -> SshStatus.HOST_KEY
            is SshAuthentication -> SshStatus.AUTH_FAILED
            else -> SshStatus.LOST
        }

        closeFiles(id)
        val specific = if (error is SshHostKey || error is SshAuthentication) error else error.cause ?: error
        val message = when (specific) {
            is SshHostKey -> if (specific.expected == null) "Verify the server fingerprint before connecting."
                else "The server key changed. Verify the new fingerprint directly on the host."
            is SshAuthentication -> specific.message ?: "SSH authentication failed."
            is UnknownHostException -> "Could not resolve the SSH hostname."
            is SocketTimeoutException -> "The SSH server did not respond in time."
            is ConnectException -> "Could not connect to the SSH port."
            else -> error.localizedMessage?.take(240) ?: "The SSH connection closed."
        }
        update(id) { it.copy(status = status, connectedAt = null, hostKey = error as? SshHostKey,
            needsCredentials = status == SshStatus.AUTH_FAILED, message = message) }

        if (status == SshStatus.LOST && tab(id)?.autoReconnect == true && entry.retries < 3) {
            val seconds = 2L shl entry.retries++
            update(id) { it.copy(status = SshStatus.RECONNECTING, message = "Retrying in ${seconds}s. $message") }
            delay(seconds * 1000)
            if (entry.run === run) start(id, retry = true)
        }
    }

    fun stop(id: String, status: SshStatus = SshStatus.DISCONNECTED, message: String? = null) {
        val entry = entries[id] ?: return
        entry.loading?.cancel()
        entry.powerJob?.cancel()
        entry.run?.let { run ->
            run.connection.close()
            run.job?.cancel()
            entry.run = null
        }

        closeFiles(id)
        update(id) { it.copy(status = status, connectedAt = null, hostKey = null, needsCredentials = false,
            powerPending = false, message = message) }
    }

    fun closeTab(id: String) {
        stop(id)
        entries.remove(id)?.let {
            it.secret?.privateKey?.fill(0)
            it.runtime.dispose()
        }
        tabs.update { list -> list.filterNot { it.id == id } }
        if (selected.value == id) selected.value = tabs.value.lastOrNull()?.id
        if (fileSelection.value == id) fileSelection.value = null
    }

    fun openFiles(id: String) {
        if (tab(id) == null) return

        fileSelection.value = id
        if (browsers.value[id] == null) listFiles(id)
    }

    fun power(id: String, action: HostPower) {
        val entry = entries[id] ?: return
        val run = entry.run ?: return
        if (tab(id)?.status != SshStatus.CONNECTED || entry.powerJob?.isActive == true) return

        val password = entry.secret?.password.orEmpty()
        update(id) { it.copy(powerPending = true, powerMessage = "Requesting ${action.label.lowercase()}…") }
        entry.powerJob = viewModelScope.launch {
            val message = try {
                val result = runInterruptible(Dispatchers.IO) { run.connection.power(action, password) }
                when (result.exitCode) {
                    0 -> "${action.label} accepted by the host."
                    -1 -> "${action.label} unconfirmed. ${result.output.take(240).ifBlank { "The host did not report an exit status." }}"
                    else -> "${action.label} failed. ${result.output.take(240).ifBlank { "Exit status ${result.exitCode}." }}"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "${action.label} unconfirmed. The SSH channel did not complete."
            }
            update(id) { it.copy(powerPending = false, powerMessage = message) }
        }
    }

    suspend fun inspectPath(id: String, path: String): RemotePath =
        withFileConnection(id) { inspectPath(path) }

    suspend fun suggestFiles(id: String, directory: String): List<RemoteFile> =
        withFileConnection(id) { files(directory).second }

    private suspend fun <T> withFileConnection(id: String, action: SshConnection.() -> T): T {
        val active = entries[id]?.run ?: throw IOException("SSH connection is closed.")
        if (tab(id)?.status != SshStatus.CONNECTED) throw IOException("SSH connection is closed.")

        val result = runInterruptible(Dispatchers.IO) { active.connection.action() }
        // A reconnect may replace the session while an SFTP request is still on the IO dispatcher.
        if (entries[id]?.run !== active) throw IOException("SSH connection changed.")

        return result
    }

    fun listFiles(id: String, path: String = ".") {
        if (tab(id)?.status != SshStatus.CONNECTED || browsers.value[id]?.busy == true) return

        val connection = entries[id]?.run?.connection ?: return
        fileJobs.remove(id)?.cancel()
        setBrowser(id, FileBrowser(id, path))

        fileJobs[id] = viewModelScope.launch {
            try {
                val (directory, items) = runInterruptible(Dispatchers.IO) { connection.files(path) }
                setBrowser(id, FileBrowser(id, directory, items, busy = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setBrowser(id, FileBrowser(id, path, busy = false, message = e.localizedMessage ?: "Could not list files."))
            }
        }
    }

    fun download(id: String, path: String, resolver: ContentResolver, destination: Uri) {
        val connection = entries[id]?.run?.connection ?: return
        if (browsers.value[id]?.busy != false) return

        updateBrowser(id) { it.copy(busy = true, message = "Downloading…") }

        fileJobs[id] = viewModelScope.launch {
            try {
                runInterruptible(Dispatchers.IO) {
                    val stream = resolver.openOutputStream(destination, "wt") ?: throw IOException("File unavailable.")
                    stream.use { connection.download(path, it) }
                }
                updateBrowser(id) { it.copy(busy = false, message = "File saved.") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateBrowser(id) { it.copy(busy = false, message = "Download incomplete. ${e.localizedMessage.orEmpty()}") }
            }
        }
    }

    fun downloadFolder(id: String, path: String, resolver: ContentResolver, tree: Uri) {
        val connection = entries[id]?.run?.connection ?: return
        if (browsers.value[id]?.busy != false) return

        updateBrowser(id) { it.copy(busy = true, message = "Downloading folder…") }

        fileJobs[id] = viewModelScope.launch {
            var completed = 0
            try {
                val job = currentCoroutineContext()
                val skipped = runInterruptible(Dispatchers.IO) {
                    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                    fun create(parent: Uri, mime: String, name: String): Uri =
                        DocumentsContract.createDocument(resolver, parent, mime, name)
                            ?: throw IOException("Android could not create $name.")

                    val name = path.trimEnd('/').substringAfterLast('/').ifEmpty { "SFTP" }
                    connection.downloadFolder(
                        path, createDestination = { create(parent, DocumentsContract.Document.MIME_TYPE_DIR, name) },
                        createDirectory = { target, folder ->
                            create(target, DocumentsContract.Document.MIME_TYPE_DIR, folder)
                        },
                        writeFile = { target, file, write ->
                            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.substringAfterLast('.', "").lowercase())
                                ?: "application/octet-stream"
                            val destination = create(target, mime, file)

                            try {
                                val stream = resolver.openOutputStream(destination, "wt") ?: throw IOException("File unavailable.")
                                stream.use(write)
                                job.ensureActive()

                                completed++
                                if (job.isActive) updateBrowser(id) { it.copy(message = "Files saved: $completed") }
                            } catch (e: Exception) {
                                runCatching { DocumentsContract.deleteDocument(resolver, destination) }
                                throw e
                            }
                        },
                        checkActive = { job.ensureActive() },
                    )
                }

                val note = if (skipped > 0) " Skipped $skipped links or special files." else ""
                updateBrowser(id) { it.copy(busy = false, message = "Folder saved. Files: $completed.$note") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateBrowser(id) { it.copy(busy = false, message =
                    "Folder download incomplete. Files saved: $completed. ${e.localizedMessage.orEmpty()}") }
            }
        }
    }

    private fun closeFiles(id: String) {
        fileJobs.remove(id)?.cancel()
        browsers.update { it - id }
    }

    private fun setBrowser(id: String, value: FileBrowser) = browsers.update { it + (id to value) }

    private fun updateBrowser(id: String, change: (FileBrowser) -> FileBrowser) =
        browsers.update { all -> all[id]?.let { all + (id to change(it)) } ?: all }

    private fun tab(id: String) = tabs.value.firstOrNull { it.id == id }

    private fun update(id: String, change: (TerminalTab) -> TerminalTab) =
        tabs.update { list -> list.map { if (it.id == id) change(it) else it } }

    override fun onCleared() {
        entries.keys.toList().forEach(::closeTab)
    }
}
