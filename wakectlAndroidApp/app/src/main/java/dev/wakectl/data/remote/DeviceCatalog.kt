package dev.wakectl.data.remote

import java.util.UUID

fun deviceId(): String = UUID.randomUUID().toString().replace("-", "")

enum class TargetProtocol { LEGACY, TARGETED }

enum class ConnectionKind { SSH, SFTP }

data class ConnectionProfile(
    val id: String = deviceId(),
    val kind: ConnectionKind,
    val computerId: String? = null,
    val endpoint: SshProfile = SshProfile(),
)

data class Computer(
    val id: String = deviceId(),
    val name: String = "",
    val mac: String = "",
    val localIp: String = "",
    val probePort: String = "",
    val controllerId: String? = null,
    val ssh: SshProfile? = null,
    val protocol: TargetProtocol = TargetProtocol.TARGETED,
    val synced: Boolean = false,
    val agentAddress: String = "",
) {
    val wakeReady get() = controllerId != null && synced

    fun sameTarget(other: Computer) = id == other.id && controllerId == other.controllerId &&
        protocol == other.protocol && mac.equals(other.mac, true) && localIp == other.localIp && probePort == other.probePort

    fun firmwareTargetValid() = mac.matches(macPattern) &&
        (mac.take(2).toInt(16) and 1) == 0 && !mac.equals("00:00:00:00:00:00", true) && lanProbeValid()

    fun lanProbeValid() =
        localIp.isEmpty() && probePort.isEmpty() || validLanAddress(localIp) && probePort.toIntOrNull() in 1..65535

    private companion object {
        val macPattern = Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")
    }
}

internal fun validLanAddress(address: String): Boolean {
    val parts = address.split('.')
    return parts.size == 4 && parts.first().toIntOrNull() in 1..223 &&
        parts.all { it.length in 1..3 && it.all { c -> c in '0'..'9' } && it.toIntOrNull() in 0..255 }
}

data class Controller(
    val id: String = deviceId(),
    val name: String = "",
    val topic: String = "",
    val brokerId: String? = null,
)

data class MqttBroker(
    val id: String = deviceId(),
    val name: String = "",
    val host: String = "",
    val port: String = "8883",
    val username: String = "",
    val password: String = "",
) {
    fun settings(topic: String) = BrokerSettings(host, port, username, password, topic)
    override fun toString() = "MqttBroker([redacted])"
}

data class DeviceCatalog(
    val computers: List<Computer> = emptyList(),
    val controllers: List<Controller> = emptyList(),
    val brokers: List<MqttBroker> = emptyList(),
    val connectionProfiles: List<ConnectionProfile> = emptyList(),
) {
    fun withConnectionProfiles(profiles: List<ConnectionProfile>): DeviceCatalog {
        // The computer panel uses the first SSH profile for its connection and power actions.
        return copy(connectionProfiles = profiles, computers = computers.map { computer ->
            val ssh = profiles.firstOrNull { it.kind == ConnectionKind.SSH && it.computerId == computer.id }
            computer.copy(ssh = ssh?.endpoint)
        })
    }

    fun importConnectionProfiles(standalone: List<SshProfile>): DeviceCatalog {
        val embedded = computers.mapNotNull { computer ->
            computer.ssh?.normalized()?.let { computer.id to it }
        }

        val profiles = embedded + standalone.map(SshProfile::normalized).distinct()
            .filter { endpoint -> embedded.none { it.second == endpoint } }
            .map { null to it }

        // Previously the same endpoints were available for both protocols.
        return withConnectionProfiles(ConnectionKind.entries.flatMap { kind ->
            profiles.map { (id, endpoint) -> ConnectionProfile(kind = kind, computerId = id, endpoint = endpoint) }
        })
    }

    fun route(computer: Computer): Controller? =
        controllers.firstOrNull { it.id == computer.controllerId && mqtt(it) != null }

    fun mqtt(controller: Controller): BrokerSettings? = brokers.firstOrNull { it.id == controller.brokerId }
        ?.settings(controller.topic)?.takeIf { it.validation().isEmpty() }

    // Only the controller and its registered target are allowed to answer a pending request.
    fun recipient(controllerId: String, targetId: String?, requesterId: String): Computer? =
        computers.firstOrNull {
            it.id == requesterId && it.controllerId == controllerId &&
                if (it.protocol == TargetProtocol.LEGACY) targetId == null else targetId == it.id
        }

    fun routedReply(payload: String, fromController: String, expectedController: String,
        expectedNonce: String, computerId: String?): WakeProtocol.Envelope? {
        val envelope = WakeProtocol.unwrap(payload) ?: return null
        if (fromController != expectedController || envelope.body.substringBefore(' ') != expectedNonce) return null
        if (computerId == null) return envelope.takeIf { it.target == null }

        return envelope.takeIf { recipient(fromController, it.target, computerId) != null }
    }

    companion object {
        fun migrate(legacy: BrokerSettings?, ssh: List<SshProfile>): DeviceCatalog {
            if (legacy == null) return DeviceCatalog().importConnectionProfiles(ssh)

            val broker = MqttBroker(name = legacy.host, host = legacy.host, port = legacy.port,
                username = legacy.username, password = legacy.password)
            val controller = Controller(name = legacy.device, topic = legacy.device, brokerId = broker.id)
            // The old MAC, LAN address and probe port are stored on the controller.
            // Standalone SSH profiles have no verified association with that MAC.

            val computer = Computer(name = legacy.device, controllerId = controller.id,
                protocol = TargetProtocol.LEGACY, synced = true, ssh = ssh.map(SshProfile::normalized).distinct().singleOrNull())

            return DeviceCatalog(listOf(computer), listOf(controller), listOf(broker)).importConnectionProfiles(ssh)
        }
    }
}
