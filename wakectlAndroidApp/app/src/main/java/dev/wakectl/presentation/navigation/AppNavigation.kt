package dev.wakectl.presentation.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.wakectl.data.remote.Computer
import dev.wakectl.data.remote.ConnectionKind
import dev.wakectl.data.remote.ssh.HostPower
import dev.wakectl.data.remote.ssh.SshAuthentication
import dev.wakectl.data.remote.ssh.SshHostKey
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import dev.wakectl.presentation.WakectlViewModel
import dev.wakectl.presentation.screens.settings.SettingsSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import dev.wakectl.presentation.components.BottomNavigationItem
import dev.wakectl.presentation.components.ScreenHeader
import dev.wakectl.presentation.screens.access.RemoteAccessScreen
import dev.wakectl.presentation.screens.controller.ControllerScreen
import dev.wakectl.presentation.screens.hosts.HostsScreen
import dev.wakectl.presentation.screens.hosts.HostSystemScreen
import dev.wakectl.presentation.screens.monitoring.HostMonitoringScreen
import dev.wakectl.presentation.screens.logs.LogDatesScreen
import dev.wakectl.presentation.screens.logs.LogDeviceFilters
import dev.wakectl.presentation.screens.logs.LogsScreen
import dev.wakectl.presentation.screens.settings.SettingsEditorScreen
import dev.wakectl.presentation.screens.settings.SettingsOverview
import dev.wakectl.presentation.screens.settings.SettingsPage
import dev.wakectl.presentation.screens.settings.SettingsNote
import dev.wakectl.presentation.screens.settings.SettingsSectionScreen
import dev.wakectl.presentation.screens.terminal.SftpScreen
import dev.wakectl.presentation.screens.terminal.SshComputerCheck
import dev.wakectl.presentation.screens.terminal.SshStatus
import dev.wakectl.presentation.screens.terminal.TerminalScreen
import dev.wakectl.presentation.screens.terminal.TerminalViewModel
import dev.wakectl.ui.theme.Copper
import java.time.LocalDate
import java.time.format.DateTimeParseException

@Composable
fun AppNavigation(viewModel: WakectlViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val terminal: TerminalViewModel = hiltViewModel()
    val tabs by terminal.state.collectAsStateWithLifecycle()
    val controller = rememberNavController()
    val scope = rememberCoroutineScope()

    val testSsh: (Computer) -> Unit = { computer ->
        if (computer.ssh != null && !viewModel.uiState.value.computers[computer.id].let { it?.sshChecking == true }) {
            viewModel.recordSsh(computer, busy = true)
            scope.launch {
                var error: String? = null
                var result: SshComputerCheck? = null

                try {
                    result = terminal.checkComputer(computer)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = sshError(e)
                } finally {
                    viewModel.recordSsh(computer, busy = false, result = result, error = error)
                }
            }
        }
    }
    val power: (Computer, HostPower) -> Unit = { computer, action ->
        val snapshot = viewModel.uiState.value
        if (snapshot.catalog.computers.any { it == computer } && computer.ssh != null &&
            snapshot.computers[computer.id]?.powerPending != true) {
            viewModel.recordPower(computer, action.label, busy = true)
            scope.launch {
                var accepted: Boolean? = null
                var detail: String? = null

                try {
                    val result = terminal.powerComputer(computer, action)
                    accepted = result.exitCode.takeIf { it >= 0 }?.let { it == 0 }
                    detail = result.output.take(240).takeIf { it.isNotBlank() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    detail = sshError(e)
                } finally {
                    viewModel.recordPower(computer, action.label, busy = false, accepted = accepted, detail = detail)
                }
            }
        }
    }

    val refresh: (Computer) -> Unit = {
        viewModel.refresh(it.id)
        testSsh(it)
    }

    LaunchedEffect(state.storageReady, state.catalog.computers, state.catalog.connectionProfiles) {
        if (state.storageReady) terminal.syncComputers(state.catalog)
    }
    LaunchedEffect(terminal, viewModel) {
        var previous = emptyMap<String, SshStatus>()
        terminal.state.collect { sessions ->
            sessions.forEach { session ->
                if (previous[session.id] != session.status) {
                    viewModel.recordSshSession(session.computerId, session.computerName, session.status)
                }
            }
            previous = sessions.associate { it.id to it.status }
        }
    }

    val openRemote: (Computer, Boolean) -> Unit = { computer, files ->
        if (terminal.openComputer(computer, files)) controller.openTab(if (files) Screen.FILES else Screen.TERMINAL)
    }
    val editSetting: (SettingsSection, String) -> Unit = { section, id ->
        viewModel.clearCatalogError()
        controller.openDetail("settings/${section.path}/$id")
    }
    val editComputer: (Computer) -> Unit = { editSetting(SettingsSection.COMPUTERS, it.id) }
    val pickComputer: (Computer) -> Unit = { controller.openDetail("home/${it.id}") }
    val openHostSystem: (Computer) -> Unit = { controller.openDetail("home/${it.id}/system") }
    val openMonitoring: (Computer) -> Unit = { controller.openDetail("home/${it.id}/monitoring") }
    val addComputer = { editSetting(SettingsSection.COMPUTERS, "new") }
    val openHostLogs: (Computer) -> Unit = {
        controller.openDetail(LogDeviceFilters(it.id, it.controllerId).route(LogHostRoute))
    }
    val editProfile: (ConnectionKind, String) -> Unit = { kind, id ->
        viewModel.clearCatalogError()
        val screen = if (kind == ConnectionKind.SSH) Screen.TERMINAL else Screen.FILES
        controller.openDetail("${screen.route}/profile/$id")
    }
    val back: () -> Unit = { controller.popBackStack() }

    val entry by controller.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    var immersive by rememberSaveable { mutableStateOf(false) }
    val terminalOpen = route == Screen.TERMINAL.route
    val hostDetail = route in setOf("home/{id}", "home/{id}/system", "home/{id}/monitoring")

    val selectedTab = Screen.entries.firstOrNull { it.route == route?.substringBefore('/') }
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Scaffold(
        modifier = Modifier.fillMaxSize().background(Copper.Background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        containerColor = Copper.Background,
        contentWindowInsets = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom),
        bottomBar = {
            AnimatedVisibility(
                visible = selectedTab != null && !keyboardVisible && !(terminalOpen && immersive),
                enter = slideInVertically(tween(150, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(150)),
                exit = slideOutVertically(tween(150, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(150)),
            ) {
                Row(Modifier.fillMaxWidth().background(Copper.Surface).navigationBarsPadding().selectableGroup()) {
                    Screen.entries.forEach { screen ->
                        BottomNavigationItem(screen.label, screen.icon, selectedTab == screen,
                            true, Modifier.weight(1f)) { controller.openTab(screen) }
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (!(terminalOpen && immersive) && !hostDetail && route?.startsWith("settings") != true) {
                val section = when (route?.substringBefore('/')) {
                    "terminal" -> "terminal"
                    Screen.FILES.route -> "files"
                    "logs" -> "logs"
                    else -> "home"
                }
                ScreenHeader("wakectl/$section")
            }
            NavHost(controller, startDestination = Screen.HOSTS.route, modifier = Modifier.weight(1f),
                enterTransition = { fadeIn(tween(130)) }, exitTransition = { fadeOut(tween(130)) }) {
                composable(Screen.HOSTS.route) {
                    HostsScreen(state, tabs, events = state.events, select = pickComputer, add = addComputer,
                        edit = editComputer, wake = viewModel::wake, refresh = refresh, remote = openRemote, power = power, back = back,
                        openLogs = openHostLogs, openSystem = openHostSystem, openMonitoring = openMonitoring)
                }

                composable("home/{id}") { computerEntry ->
                    HostsScreen(state, tabs, detailId = computerEntry.arguments?.getString("id"), events = state.events,
                        select = pickComputer, add = addComputer, edit = editComputer,
                        wake = viewModel::wake, refresh = refresh, remote = openRemote, power = power, back = back,
                        openLogs = openHostLogs, openSystem = openHostSystem, openMonitoring = openMonitoring)
                }

                composable("home/{id}/system") { systemEntry ->
                    val id = systemEntry.arguments?.getString("id")
                    val computer = state.catalog.computers.firstOrNull { it.id == id }
                    HostSystemScreen(computer, state.loading, back, editComputer)
                }

                composable("home/{id}/monitoring") { monitoringEntry ->
                    val id = monitoringEntry.arguments?.getString("id")
                    val computer = state.catalog.computers.firstOrNull { it.id == id }
                    HostMonitoringScreen(computer, state.loading, back, editComputer)
                }

                composable(Screen.TERMINAL.route) {
                    TerminalScreen(terminal, immersive, { immersive = it },
                        state.catalog, state.storageReady,
                        addProfile = { editProfile(ConnectionKind.SSH, "new") },
                        editProfile = { editProfile(it.kind, it.id) })
                }

                composable(Screen.FILES.route) {
                    SftpScreen(terminal, { controller.openTab(Screen.TERMINAL) }, state.catalog, state.storageReady,
                        addProfile = { editProfile(ConnectionKind.SFTP, "new") },
                        editProfile = { editProfile(it.kind, it.id) })
                }

                for ((screen, kind) in listOf(Screen.TERMINAL to ConnectionKind.SSH, Screen.FILES to ConnectionKind.SFTP)) {
                    composable("${screen.route}/profile/{id}") { profileEntry ->
                        val id = profileEntry.arguments?.getString("id")
                        val profile = state.catalog.connectionProfiles.firstOrNull { it.id == id && it.kind == kind }

                        if (id == "new" || profile != null) {
                            RemoteAccessScreen(state, viewModel, kind, profile) {
                                if (controller.currentBackStackEntry == profileEntry) back()
                            }
                        } else if (state.storageReady) {
                            LaunchedEffect(Unit) { if (controller.currentBackStackEntry == profileEntry) back() }
                        }
                    }
                }

                composable(Screen.LOGS.route) {
                    LogsScreen(state.events, state.logError, clear = viewModel::clearLogs,
                        openDates = { controller.openDetail(LogDatesRoute) })
                }

                composable(LogHostRoute + LogFilterQuery, arguments = logFilterArguments) { logEntry ->
                    val filters = logEntry.deviceFilters()
                    LogsScreen(state.events, state.logError, clear = viewModel::clearLogs,
                        openDates = { controller.openDetail(it.route(LogDatesRoute)) }, back = back,
                        initialFilters = filters,
                        computerName = state.catalog.computers.firstOrNull { it.id == filters.computerId }?.name,
                        controllerName = state.catalog.controllers.firstOrNull { it.id == filters.controllerId }?.name)
                }

                composable(LogDatesRoute + LogFilterQuery, arguments = logFilterArguments) { datesEntry ->
                    val filters = datesEntry.deviceFilters()
                    val matching = remember(state.events, filters) { state.events.filter(filters::matches) }
                    LogDatesScreen(matching, back = back,
                        openDay = { controller.openDetail(filters.route("$LogDatesRoute/$it")) })
                }

                composable("$LogDatesRoute/{date}$LogFilterQuery", arguments = logFilterArguments + navArgument("date") {
                    type = NavType.StringType
                }) { logEntry ->
                    val date = logEntry.arguments?.getString("date")?.let {
                        try {
                            LocalDate.parse(it)
                        } catch (_: DateTimeParseException) {
                            null
                        }
                    }

                    if (date != null) {
                        val filters = logEntry.deviceFilters()
                        LogsScreen(state.events, state.logError, date = date, back = back, initialFilters = filters,
                            computerName = state.catalog.computers.firstOrNull { it.id == filters.computerId }?.name,
                            controllerName = state.catalog.controllers.firstOrNull { it.id == filters.controllerId }?.name)
                    } else {
                        LaunchedEffect(Unit) { controller.popBackStack() }
                    }
                }

                composable(Screen.SETTINGS.route) {
                    SettingsOverview(state, terminal.preferences.light, terminal.preferences.fontSize,
                        terminal.preferences.autoReconnect) { section ->
                        controller.openDetail("settings/${section.path}")
                    }
                }

                for (section in SettingsSection.entries) {
                    composable("settings/${section.path}") {
                        val connectedComputers = if (section == SettingsSection.COMPUTERS) {
                            tabs.filter { it.status == SshStatus.CONNECTED }.mapNotNull { it.computerId }.toSet()
                        } else emptySet()
                        SettingsSectionScreen(state, section, terminal.preferences, connectedComputers) {
                            editSetting(section, it)
                        }
                    }
                }

                for (section in listOf(SettingsSection.COMPUTERS, SettingsSection.CONTROLLERS, SettingsSection.BROKERS)) {
                    composable("settings/${section.path}/{id}") { editEntry ->
                        val id = editEntry.arguments?.getString("id") ?: return@composable
                        SettingsEditorScreen(state, viewModel, section, id,
                            back = { if (controller.currentBackStackEntry == editEntry) back() },
                            provision = { controller.openDetail("$ControllerRoute/${it.id}") }, testSsh = testSsh)
                    }
                }

                composable("$ControllerRoute/{id}") { setupEntry ->
                    val id = setupEntry.arguments?.getString("id")
                    val selectedController = state.catalog.controllers.firstOrNull { it.id == id }

                    if (selectedController == null) {
                        SettingsPage("wakectl/settings/controllers/setup") {
                            SettingsNote(if (state.loading) "Loading controller…" else "Controller unavailable.")
                        }
                    } else selectedController.let {
                        val computers = state.catalog.computers.filter { pc -> pc.controllerId == id }
                        val broker = state.catalog.brokers.firstOrNull { broker -> broker.id == it.brokerId }
                        ControllerScreen(back, it, computers, broker,
                            onProvisioned = { targets, mac, ip, port ->
                                viewModel.rememberProvisionedTargets(it, computers, targets, mac, ip, port)
                            })
                    }
                }
            }
        }
    }
}

private fun NavController.openTab(screen: Screen) {
    val current = currentBackStackEntry ?: return
    if (!current.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return

    val currentRoute = current.destination.route ?: return
    if (currentRoute == screen.route) return
    if (currentRoute.substringBefore('/') == screen.route && popBackStack(screen.route, inclusive = false)) return

    navigate(screen.route) {
        popUpTo(graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun NavController.openDetail(route: String) {
    if (currentBackStackEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != true) return

    navigate(route) { launchSingleTop = true }
}

private const val ControllerRoute = "settings/controllers/setup"
private const val LogDatesRoute = "logs/dates"
private const val LogHostRoute = "logs/host"
private const val LogFilterQuery = "?computerId={computerId}&controllerId={controllerId}"

private val logFilterArguments = listOf("computerId", "controllerId").map { key ->
    navArgument(key) {
        type = NavType.StringType
        nullable = true
        defaultValue = null
    }
}

private fun NavBackStackEntry.deviceFilters() =
    LogDeviceFilters(arguments?.getString("computerId"), arguments?.getString("controllerId"))

private fun LogDeviceFilters.route(path: String): String {
    val query = listOfNotNull(
        computerId?.let { "computerId=${Uri.encode(it)}" },
        controllerId?.let { "controllerId=${Uri.encode(it)}" },
    ).joinToString("&")

    return if (query.isEmpty()) path else "$path?$query"
}

private fun sshError(error: Exception): String = when {
    error is SshHostKey || error.message == "Verify the host in Terminal first." -> "Verify the SSH fingerprint in Terminal."
    error is SshAuthentication || error.message == "Save SSH credentials in Terminal first." ->
        "Check and save SSH credentials in Terminal."
    error is UnknownHostException -> "SSH hostname could not be resolved."
    error is SocketTimeoutException -> "SSH connection timed out."
    error is ConnectException -> "Could not connect to the SSH port."
    else -> "SSH connection failed."
}
