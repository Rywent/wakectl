package dev.wakectl.presentation

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.wakectl.data.local.*
import dev.wakectl.data.remote.*
import dev.wakectl.data.repository.WakeRepository
import dev.wakectl.presentation.screens.terminal.SshComputerCheck
import dev.wakectl.presentation.screens.terminal.SshStatus
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlin.random.Random
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class Link(val label: String) {
    UNCONFIGURED("NOT CONFIGURED"), CONNECTING("CONNECTING"), ONLINE("ONLINE"),
    RECONNECTING("RECONNECTING"), OFFLINE("OFFLINE")
}

enum class Availability { UNKNOWN, ONLINE, OFFLINE }
enum class Wake(val label: String) {
    IDLE("READY"), WAITING_FOR_CONTROLLER("WAITING FOR CONTROLLER"), WAITING("WAKE REQUESTED"),
    SENT("MAGIC PACKET SENT"), FAILED("UDP SEND FAILED"), TIMEOUT("SEND UNCONFIRMED"),
    NO_AGENT("WAKE AGENT NO RESPONSE");
    val inProgress get() = this == WAITING_FOR_CONTROLLER || this == WAITING
}

data class ComputerState(
    val wake: Wake = Wake.IDLE,
    val checking: Boolean = false,
    val localAddress: String? = null,
    val lanReachable: Boolean = false,
    val lastCheck: Long? = null,
    val error: String? = null,
    val ssh: Availability = Availability.UNKNOWN,
    val sshChecking: Boolean = false,
    val sshCheckedAt: Long? = null,
    val sshError: String? = null,
    val sshLocalAddress: String? = null,
    val powerPending: Boolean = false,
    val powerMessage: String? = null,
)

data class ControllerState(
    val link: Link = Link.UNCONFIGURED,
    val availability: Availability = Availability.UNKNOWN,
    val checking: Boolean = false,
    val lastCheck: Long? = null,
    val error: String? = null,
)

data class BrokerCheck(val busy: Boolean = false, val message: String? = null)

data class WakectlUiState(
    val catalog: DeviceCatalog = DeviceCatalog(),
    val computers: Map<String, ComputerState> = emptyMap(),
    val controllers: Map<String, ControllerState> = emptyMap(),
    val brokers: Map<String, BrokerCheck> = emptyMap(),
    val loading: Boolean = true,
    val storageReady: Boolean = false,
    val editing: Boolean = false,
    val catalogError: String? = null,
    val events: List<LogEntry> = emptyList(),
    val logError: String? = null,
)

@HiltViewModel
class WakectlViewModel @Inject constructor(
    private val preferences: BrokerPreferences,
    private val sshPreferences: SshPreferences,
    private val repository: WakeRepository,
    private val eventLog: EventLogStore,
) : ViewModel() {
    private val state = MutableStateFlow(WakectlUiState())
    val uiState = state.asStateFlow()

    private val catalogLock = Mutex()
    private val computerJobs = mutableMapOf<String, Job>()
    private val brokerJobs = mutableMapOf<String, Job>()
    private val controllerChecks = mutableMapOf<String, Job>()

    private val logWrites = Channel<List<LogEntry>>(Channel.CONFLATED)
    private var restoreLogs = true

    private class Pending(val controller: String, val computer: String?, val target: String?) {
        val active = AtomicBoolean(true)
        val reply = Channel<String>(1)
    }

    private class TargetNotRegistered : IllegalStateException()
    private data class Outgoing(val payload: String, val request: Pending)

    private class ControllerLink(val controller: Controller, val settings: BrokerSettings) {
        val outgoing = ConcurrentLinkedQueue<Outgoing>()
        var job: Job? = null
        var generation = 0
    }

    private val links = mutableMapOf<String, ControllerLink>()
    private val pending = mutableMapOf<String, Pending>()

    init {
        viewModelScope.launch {
            val saved = try {
                withContext(Dispatchers.IO) { eventLog.load() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state.update { it.copy(logError = "Could not read the saved event history.") }
                emptyList()
            }

            val current = state.value.events

            // Live events can arrive during the disk read. A concurrent Clear must win over the saved history.
            if (restoreLogs && saved.isNotEmpty())
                state.update { it.copy(events = (saved + current).takeLast(EventLogStore.maxEntries)) }

            if (current.isNotEmpty() || !restoreLogs) logWrites.trySend(state.value.events)

            for (events in logWrites) {
                val error = try {
                    withContext(Dispatchers.IO) { eventLog.save(events) }
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    "Could not save the event history."
                }

                state.update { it.copy(logError = error) }
            }
        }
        viewModelScope.launch {
            try {
                val catalog = withContext(Dispatchers.IO) { preferences.loadCatalog(sshPreferences::loadLegacyProfiles) }
                publishCatalog(catalog)
                state.update { it.copy(storageReady = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state.update { it.copy(catalogError = "Could not load or migrate saved settings.") }
                report(Severity.ERROR, Source.APP, "Could not load or migrate saved settings.", Category.CONFIGURATION)
            } finally {
                state.update { it.copy(loading = false) }
            }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(1_000)
                val now = now()
                state.update { current ->
                    val updated = current.computers.mapValues { (_, runtime) ->
                        runtime.copy(
                            lanReachable = runtime.lanReachable && runtime.lastCheck?.let { now - it < 30 } == true,
                            ssh = if (runtime.sshCheckedAt?.let { now - it >= 30 } == true)
                                Availability.UNKNOWN else runtime.ssh,
                        )
                    }
                    val controllers = current.controllers.mapValues { (_, runtime) ->
                        if (!runtime.checking && runtime.availability == Availability.ONLINE &&
                            runtime.lastCheck?.let { now - it >= 45 } == true)
                            runtime.copy(availability = Availability.UNKNOWN)
                        else runtime
                    }
                    current.copy(computers = updated, controllers = controllers)
                }
            }
        }
    }

    fun clearCatalogError() = state.update { it.copy(catalogError = null) }

    fun save(computer: Computer, onSaved: () -> Unit = {}) = change(onSaved) { catalog ->
        val previous = catalog.computers.firstOrNull { it.id == computer.id }
        val siblings = catalog.computers.filter { it.id != computer.id && computer.controllerId != null &&
            it.controllerId == computer.controllerId }

        require(computer.protocol != TargetProtocol.LEGACY || siblings.none { it.protocol == TargetProtocol.LEGACY }) {
            "A controller can have only one legacy target."
        }
        require(computer.mac.isEmpty() || siblings.none { it.mac.equals(computer.mac, true) }) {
            "This MAC is already assigned to a computer on this controller."
        }
        require(computer.localIp.isEmpty() || siblings.none { it.localIp == computer.localIp }) {
            "This LAN address is already assigned to a computer on this controller."
        }
        require(computer.protocol != TargetProtocol.TARGETED || siblings.count { it.protocol == TargetProtocol.TARGETED } < 8) {
            "This controller supports up to eight named computers."
        }

        val updated = computer.copy(synced = previous?.let { it.synced && it.sameTarget(computer) } == true)
        catalog.copy(computers = catalog.computers.replace(updated) { it.id == computer.id })
    }

    fun saveConnectionProfile(profile: ConnectionProfile, onSaved: () -> Unit) = change(onSaved) { catalog ->
        require(catalog.computers.any { it.id == profile.computerId }) { "Select an existing computer." }

        val endpoint = profile.endpoint.normalized()
        require(endpoint.address("ssh") != null) { "Enter a valid address, username, and port from 1 to 65535." }

        catalog.withConnectionProfiles(
            catalog.connectionProfiles.replace(profile.copy(endpoint = endpoint)) { it.id == profile.id }
        )
    }

    fun deleteConnectionProfile(id: String, onSaved: () -> Unit) = change(onSaved) { catalog ->
        catalog.withConnectionProfiles(catalog.connectionProfiles.filterNot { it.id == id })
    }

    fun save(controller: Controller, onSaved: () -> Unit = {}) = change(onSaved) { catalog ->
        require(catalog.controllers.none { it.id != controller.id && it.brokerId != null &&
            catalog.brokers.firstOrNull { broker -> broker.id == it.brokerId }?.let { broker ->
                val candidate = catalog.brokers.firstOrNull { b -> b.id == controller.brokerId }
                candidate != null && broker.host.equals(candidate.host, true) && broker.port.toIntOrNull() == candidate.port.toIntOrNull()
            } == true && it.topic == controller.topic }) { "This broker endpoint and controller topic are already configured." }

        val previous = catalog.controllers.firstOrNull { it.id == controller.id }
        val reset = previous?.let { it.topic != controller.topic || it.brokerId != controller.brokerId } == true
        catalog.copy(controllers = catalog.controllers.replace(controller) { it.id == controller.id },
            computers = if (!reset) catalog.computers else catalog.computers.map {
                if (it.controllerId == controller.id) it.copy(synced = false) else it
            })
    }

    fun save(broker: MqttBroker, onSaved: () -> Unit = {}) = change(onSaved) { catalog ->
        val revised = catalog.copy(brokers = catalog.brokers.replace(broker) { it.id == broker.id })
        val routes = revised.controllers.mapNotNull { revised.mqtt(it)?.let { cfg ->
            Triple(cfg.host.lowercase(), cfg.port.toInt(), cfg.device)
        } }
        require(routes.distinct().size == routes.size) { "This change would make controller routes ambiguous." }

        val previous = catalog.brokers.firstOrNull { it.id == broker.id }
        val reset = previous?.let { !it.host.equals(broker.host, true) ||
            it.port.toIntOrNull() != broker.port.toIntOrNull() } == true
        revised.copy(computers = if (!reset) catalog.computers else catalog.computers.map { computer ->
            if (catalog.controllers.any { it.id == computer.controllerId && it.brokerId == broker.id })
                computer.copy(synced = false) else computer
        })
    }

    fun deleteComputer(id: String, onSaved: () -> Unit = {}) = change(onSaved) { catalog ->
        catalog.copy(computers = catalog.computers.filterNot { it.id == id }).withConnectionProfiles(
            catalog.connectionProfiles.map { if (it.computerId == id) it.copy(computerId = null) else it }
        )
    }

    fun deleteController(id: String, onSaved: () -> Unit = {}) = change(onSaved) { current -> current.copy(
        controllers = current.controllers.filterNot { it.id == id },
        computers = current.computers.map { if (it.controllerId == id) it.copy(controllerId = null, protocol = TargetProtocol.TARGETED, synced = false) else it },
    ) }

    fun deleteBroker(id: String, onSaved: () -> Unit = {}) = change(onSaved) { current -> current.copy(
        brokers = current.brokers.filterNot { it.id == id },
        controllers = current.controllers.map { if (it.brokerId == id) it.copy(brokerId = null) else it },
    ) }

    fun rememberProvisionedTargets(
        controller: Controller, previous: List<Computer>, targets: List<Computer>, mac: String, ip: String, port: String,
    ) = change { catalog ->
        if (catalog.controllers.none { it.id == controller.id && it.topic == controller.topic && it.brokerId == controller.brokerId }) {
            catalog
        } else catalog.copy(computers = catalog.computers.map {
            if (it.controllerId != controller.id || previous.none(it::sameTarget)) it
            else if (it.protocol == TargetProtocol.LEGACY) it.copy(mac = mac, localIp = ip, probePort = port, synced = mac.isNotBlank())
            else {
                val target = targets.firstOrNull { target -> target.id == it.id }
                if (target == null) it.copy(synced = false) else it.copy(mac = target.mac, synced = true)
            }
        })
    }

    private fun change(onSaved: () -> Unit = {}, transform: (DeviceCatalog) -> DeviceCatalog) {
        if (!state.value.storageReady) return

        viewModelScope.launch {
            catalogLock.withLock {
                state.update { it.copy(editing = true, catalogError = null) }
                try {
                    val before = state.value.catalog
                    val updated = transform(before)

                    if (updated != before) {
                        withContext(Dispatchers.IO) { preferences.saveCatalog(updated) }
                        // Provisioning and navigation must only see settings that survived the disk write.
                        publishCatalog(updated)
                        logCatalogChanges(before, updated)
                    }

                    onSaved()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IllegalArgumentException) {
                    state.update { it.copy(catalogError = e.message ?: "Invalid configuration.") }
                } catch (_: Exception) {
                    state.update { it.copy(catalogError = "Could not save settings.") }
                } finally {
                    state.update { it.copy(editing = false) }
                }
            }
        }
    }

    private fun logCatalogChanges(before: DeviceCatalog, after: DeviceCatalog) {
        after.computers.filterNot { it in before.computers }.forEach { computer ->
            val exists = before.computers.any { it.id == computer.id }
            report(Severity.INFO, Source.APP, if (exists) "Computer settings updated" else "Computer added",
                Category.CONFIGURATION, computer)
        }

        before.computers.filter { old -> after.computers.none { it.id == old.id } }.forEach {
            report(Severity.INFO, Source.APP, "Computer removed", Category.CONFIGURATION, it,
                before.controllers.firstOrNull { controller -> controller.id == it.controllerId })
        }

        after.controllers.filterNot { it in before.controllers }.forEach { controller ->
            val exists = before.controllers.any { it.id == controller.id }
            report(Severity.INFO, Source.APP, if (exists) "Controller settings updated" else "Controller added",
                Category.CONFIGURATION, controller = controller)
        }
        before.controllers.filter { old -> after.controllers.none { it.id == old.id } }.forEach {
            report(Severity.INFO, Source.APP, "Controller removed", Category.CONFIGURATION, controller = it)
        }

        if (before.brokers != after.brokers)
            report(Severity.INFO, Source.APP, "MQTT broker settings updated", Category.CONFIGURATION)
    }

    private fun publishCatalog(catalog: DeviceCatalog) {
        val previous = state.value.catalog
        val replaceLinks = links.filter { (id, link) ->
            val controller = catalog.controllers.firstOrNull { it.id == id }
            controller == null || catalog.mqtt(controller) != link.settings
        }.keys.toSet()

        for (id in replaceLinks) {
            links.remove(id)?.job?.cancel()
            controllerChecks.remove(id)?.cancel()
        }

        for (computer in previous.computers) {
            val next = catalog.computers.firstOrNull { it.id == computer.id }
            if (next?.copy(ssh = computer.ssh) != computer || computer.controllerId in replaceLinks)
                computerJobs.remove(computer.id)?.cancel()
        }

        for (broker in previous.brokers) {
            if (broker !in catalog.brokers) brokerJobs.remove(broker.id)?.cancel()
        }

        state.update { old ->
            old.copy(catalog = catalog,
                computers = catalog.computers.associate { c ->
                    val prior = previous.computers.firstOrNull { it.id == c.id }
                    val runtime = old.computers[c.id]?.takeIf {
                        prior == c.copy(ssh = prior?.ssh) && c.controllerId !in replaceLinks
                    } ?: ComputerState()
                    c.id to if (prior?.ssh == c.ssh) runtime else runtime.copy(
                        ssh = Availability.UNKNOWN, sshChecking = false, sshCheckedAt = null, sshError = null,
                        sshLocalAddress = null, powerPending = false, powerMessage = null,
                    )
                },
                controllers = catalog.controllers.associate { c ->
                    c.id to (old.controllers[c.id]?.takeIf { c.id !in replaceLinks } ?: ControllerState())
                },
                brokers = catalog.brokers.associate { b ->
                    b.id to (old.brokers[b.id]?.takeIf { b in previous.brokers } ?: BrokerCheck())
                })
        }

        catalog.controllers.forEach { controller ->
            val settings = catalog.mqtt(controller) ?: return@forEach
            if (controller.id !in links) startLink(controller, settings)
        }
    }

    private fun startLink(controller: Controller, settings: BrokerSettings) {
        val link = ControllerLink(controller, settings)
        links[controller.id] = link
        controllerState(controller.id) { it.copy(link = Link.CONNECTING) }

        link.job = viewModelScope.launch {
            var backoff = 500L
            while (isActive) {
                try {
                    repository.connect(settings, {
                        var next = link.outgoing.poll()

                        // The IO loop can drain the queue after the requesting coroutine has timed out.
                        while (next != null && !next.request.active.get()) next = link.outgoing.poll()

                        next?.payload
                    }) { event ->
                        withContext(Dispatchers.Main.immediate) {
                            if (links[controller.id] === link) {
                                if (event == WakeRepository.Update.Connected) backoff = 500
                                routeEvent(link, event)
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val message = repository.describe(e)
                    controllerState(controller.id) {
                        it.copy(link = Link.RECONNECTING, availability = Availability.UNKNOWN, error = message)
                    }
                    report(Severity.WARN, Source.MQTT, message, Category.CONNECTION, controller = controller)

                    delay((backoff + Random.nextLong(250)).coerceAtMost(8_000))
                    backoff = (backoff * 2).coerceAtMost(8_000)
                }
            }
        }
    }

    private fun routeEvent(link: ControllerLink, event: WakeRepository.Update) {
        val id = link.controller.id
        when (event) {
            WakeRepository.Update.Connected -> {
                ++link.generation
                controllerState(id) { it.copy(link = Link.ONLINE, error = null) }
                report(Severity.INFO, Source.MQTT, "Connected with verified TLS", Category.CONNECTION, controller = link.controller)
            }
            is WakeRepository.Update.Presence -> {
                val presence = WakeProtocol.presence(event.value, now()) ?: return
                if (presence.session == null && event.retained && state.value.controllers[id]?.availability == Availability.ONLINE)
                    return

                if (presence.session == null || !event.retained) {
                    controllerState(id) {
                        it.copy(availability = if (presence.session == null) Availability.OFFLINE else Availability.ONLINE,
                            lastCheck = now())
                    }
                }
            }
            is WakeRepository.Update.Reply -> {
                val envelope = WakeProtocol.unwrap(event.value) ?: return
                val nonce = envelope.body.substringBefore(' ')
                val request = pending[nonce] ?: return
                if (request.target != envelope.target ||
                    state.value.catalog.routedReply(event.value, id, request.controller, nonce, request.computer) == null) return

                request.reply.trySend(envelope.body)
            }
        }
    }

    fun testBroker(id: String) {
        val broker = state.value.catalog.brokers.firstOrNull { it.id == id } ?: return
        if (brokerJobs[id]?.isActive == true) return

        brokerState(id, BrokerCheck(busy = true))
        brokerJobs[id] = viewModelScope.launch {
            val message = try {
                repository.testBroker(broker.settings("test"))
                "Broker login and TLS verified."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                repository.describe(e)
            }
            brokerState(id, BrokerCheck(message = message))
            report(Severity.INFO, Source.MQTT, "${broker.name}: $message", Category.CONNECTION)
        }
    }

    fun testController(id: String) {
        val link = links[id] ?: return
        if (controllerChecks[id]?.isActive == true) return

        controllerState(id) { it.copy(checking = true, error = null) }
        controllerChecks[id] = viewModelScope.launch {
            try {
                val alive = probe(link, null, includePc = false, deadline = elapsed() + 6_000)

                if (links[id] === link) controllerState(id) {
                    it.copy(availability = if (alive != null) Availability.ONLINE else Availability.UNKNOWN,
                        lastCheck = now(), error = if (alive == null) "Controller did not answer." else null)
                }

                report(if (alive != null) Severity.SUCCESS else Severity.WARN, Source.ESP32,
                    if (alive != null) "Controller replied" else "Controller did not answer", Category.STATUS,
                    controller = link.controller)
            } finally {
                if (links[id] === link) controllerState(id) { it.copy(checking = false) }
            }
        }
    }

    fun refresh(id: String) = operate(id, wake = false)
    fun wake(id: String) = operate(id, wake = true)

    private fun operate(id: String, wake: Boolean) {
        if (computerJobs[id]?.isActive == true) return

        val computer = state.value.catalog.computers.firstOrNull { it.id == id } ?: return
        if (!computer.wakeReady && computer.controllerId != null) {
            if (!wake) testController(computer.controllerId)
            return
        }
        if (computer.controllerId == null && !wake) return

        val link = links[computer.controllerId] ?: run {
            computerState(id) { it.copy(error = "Configure a controller and its broker first.") }
            return
        }
        val controller = state.value.catalog.controllers.firstOrNull { it.id == computer.controllerId } ?: return

        val deadline = elapsed() + if (wake) 30_000 else 6_000
        computerState(id) { it.copy(checking = true, error = null,
            wake = if (wake) Wake.WAITING_FOR_CONTROLLER else Wake.IDLE) }

        computerJobs[id] = viewModelScope.launch {
            try {
                val alive = probe(link, computer, includePc = !wake, deadline = deadline)

                if (alive == null) {
                    computerState(id) { it.copy(lastCheck = now(), localAddress = null, lanReachable = false,
                        wake = if (wake) Wake.NO_AGENT else Wake.IDLE, error = "Controller did not answer.") }
                    report(Severity.WARN, Source.ESP32, "Controller did not answer", Category.STATUS, computer, controller)
                } else {
                    controllerState(controller.id) { it.copy(availability = Availability.ONLINE, lastCheck = now()) }

                    if (!wake) {
                        computerState(id) {
                            it.copy(lastCheck = now(), localAddress = alive.pcAddress, lanReachable = alive.pcAddress != null)
                        }
                        report(Severity.INFO, Source.ESP32,
                            if (alive.pcAddress == null) "PC reachability unknown" else "PC reachable on the LAN",
                            Category.STATUS, computer, controller)
                    } else {
                        computerState(id) { it.copy(wake = Wake.WAITING, checking = false) }
                        val result = sendWake(link, computer, alive, deadline)
                        computerState(id) { it.copy(wake = result) }
                        report(if (result == Wake.SENT) Severity.SUCCESS else Severity.WARN,
                            Source.ESP32, result.label, Category.POWER, computer, controller)
                    }
                }
            } catch (_: TargetNotRegistered) {
                controllerState(controller.id) { it.copy(availability = Availability.ONLINE, lastCheck = now()) }
                computerState(id) { it.copy(lastCheck = now(), localAddress = null, lanReachable = false,
                    wake = if (wake) Wake.FAILED else Wake.IDLE,
                    error = "Controller does not have this target. Sync it in Setup via Wi-Fi.") }
                report(Severity.WARN, Source.ESP32, "Computer is not registered on the controller",
                    Category.CONFIGURATION, computer, controller)
            } finally {
                if (state.value.catalog.computers.any { it.copy(ssh = computer.ssh) == computer })
                    computerState(id) { it.copy(checking = false) }
            }
        }
    }

    private suspend fun probe(
        link: ControllerLink, computer: Computer?, includePc: Boolean, deadline: Long,
    ): WakeProtocol.Alive? {
        val id = WakeProtocol.newId()
        val target = computer?.id?.takeIf { computer.protocol == TargetProtocol.TARGETED }
        val request = Pending(link.controller.id, computer?.id, target)
        pending[id] = request

        try {
            while (elapsed() < deadline) {
                if (!awaitLink(link, deadline)) break

                enqueue(link, request, WakeProtocol.probe(id, now(), includePc))
                val reply = receive(request, deadline, 1_100)
                if (reply == "$id missing" && target != null) throw TargetNotRegistered()

                if (reply != null) WakeProtocol.alive(reply, now(), id)?.let { return it }
            }

            return null
        } finally {
            request.active.set(false)
            pending.remove(id)
        }
    }

    private suspend fun sendWake(
        link: ControllerLink, computer: Computer, alive: WakeProtocol.Alive, deadline: Long,
    ): Wake {
        val id = WakeProtocol.newId()
        val target = computer.id.takeIf { computer.protocol == TargetProtocol.TARGETED }
        val request = Pending(link.controller.id, computer.id, target)
        val command = WakeProtocol.command(id, alive.session, alive.lastSeen)
        pending[id] = request
        var generation = link.generation

        try {
            repeat(3) { attempt ->
                if (!awaitLink(link, deadline)) return Wake.TIMEOUT

                if (generation != link.generation) {
                    // Retry the same command only if the controller still owns the original session.
                    val confirmation = probe(link, computer, false, deadline)
                    if (confirmation?.session != alive.session) return Wake.TIMEOUT
                    generation = link.generation
                }

                enqueue(link, request, command)
                val reply = receive(request, deadline, if (attempt == 2) 5_000 else 2_500)
                if (reply == "$id missing" && target != null) throw TargetNotRegistered()

                if (reply != null) WakeProtocol.reply(reply)?.takeIf { it.id == id }?.let {
                    return if (it.sent) Wake.SENT else Wake.FAILED
                }
            }

            return Wake.TIMEOUT
        } finally {
            request.active.set(false)
            pending.remove(id)
        }
    }

    private suspend fun awaitLink(link: ControllerLink, deadline: Long): Boolean {
        while (elapsed() < deadline && links[link.controller.id] === link) {
            if (state.value.controllers[link.controller.id]?.link == Link.ONLINE) return true

            delay(100)
        }

        return false
    }

    private fun enqueue(link: ControllerLink, request: Pending, payload: String) {
        link.outgoing.add(Outgoing(WakeProtocol.envelope(request.target, payload), request))
    }

    private suspend fun receive(request: Pending, deadline: Long, wait: Long): String? =
        withTimeoutOrNull(minOf(wait, deadline - elapsed())) { request.reply.receive() }

    internal fun recordSshSession(id: String?, name: String?, status: SshStatus) {
        val computer = state.value.catalog.computers.firstOrNull { it.id == id }
        val severity = when (status) {
            SshStatus.CONNECTED -> Severity.SUCCESS
            SshStatus.DISCONNECTED -> Severity.INFO
            SshStatus.LOST, SshStatus.AUTH_FAILED, SshStatus.HOST_KEY -> Severity.WARN
            else -> return
        }
        report(severity, Source.SSH, status.label, Category.CONNECTION, computer, fallbackComputer = id?.let { it to name })
    }

    internal fun recordSsh(computer: Computer, busy: Boolean, result: SshComputerCheck? = null, error: String? = null) {
        if (state.value.catalog.computers.none { it == computer }) return
        if (busy) {
            computerState(computer.id) { it.copy(sshChecking = true, sshError = null) }
            return
        }

        computerState(computer.id) { it.copy(sshChecking = false,
            ssh = if (result != null) Availability.ONLINE else Availability.UNKNOWN, sshCheckedAt = now(), sshError = error,
            sshLocalAddress = result?.localAddress) }

        report(if (result != null) Severity.SUCCESS else Severity.WARN, Source.SSH,
            if (result != null) "SSH host verified" else error ?: "SSH check did not confirm availability", Category.CONNECTION, computer)
    }

    fun recordPower(computer: Computer, action: String, busy: Boolean, accepted: Boolean? = null, detail: String? = null) {
        if (state.value.catalog.computers.none { it == computer }) return

        val message = when {
            busy -> "$action requested"
            accepted == true -> "$action accepted by the host"
            accepted == false -> "$action was rejected. ${detail ?: "Check systemd support and power permissions."}"
            else -> "$action unconfirmed. ${detail ?: "The host did not report a result."}"
        }
        computerState(computer.id) {
            it.copy(powerPending = busy, powerMessage = message,
                localAddress = if (accepted == true) null else it.localAddress,
                lanReachable = accepted != true && it.lanReachable,
                sshLocalAddress = if (accepted == true) null else it.sshLocalAddress,
                ssh = if (accepted == true) Availability.UNKNOWN else it.ssh)
        }

        report(if (accepted == false) Severity.ERROR else Severity.INFO, Source.SSH, message, Category.POWER, computer)
    }

    fun clearLogs() {
        restoreLogs = false
        state.update { it.copy(events = emptyList()) }
        logWrites.trySend(emptyList())
    }

    private fun report(
        severity: Severity, source: Source, message: String, category: Category,
        computer: Computer? = null, controller: Controller? = null, fallbackComputer: Pair<String, String?>? = null,
    ) {
        val controllerId = controller?.id ?: computer?.controllerId
        val controllerName = state.value.catalog.controllers.firstOrNull { it.id == controllerId }?.name ?: controller?.name
        val event = LogEntry(now(), severity, source, message, category,
            computer?.id ?: fallbackComputer?.first, computer?.name ?: fallbackComputer?.second, controllerId, controllerName)

        state.update { it.copy(events = (it.events + event).takeLast(EventLogStore.maxEntries)) }
        logWrites.trySend(state.value.events)
    }

    private fun computerState(id: String, transform: (ComputerState) -> ComputerState) {
        state.update { old -> old.computers[id]?.let { old.copy(computers = old.computers + (id to transform(it))) } ?: old }
    }

    private fun controllerState(id: String, transform: (ControllerState) -> ControllerState) {
        state.update { old -> old.controllers[id]?.let { old.copy(controllers = old.controllers + (id to transform(it))) } ?: old }
    }

    private fun brokerState(id: String, value: BrokerCheck) {
        state.update { if (id in it.brokers) it.copy(brokers = it.brokers + (id to value)) else it }
    }

    private fun <T> List<T>.replace(value: T, isSame: (T) -> Boolean) =
        if (any(isSame)) map { if (isSame(it)) value else it } else this + value

    private fun elapsed() = SystemClock.elapsedRealtime()
    private fun now() = System.currentTimeMillis() / 1000
}
