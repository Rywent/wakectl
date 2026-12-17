package dev.wakectl.data.remote

import org.junit.Assert.*
import org.junit.Test

class DeviceCatalogTest {
    private val brokerA = MqttBroker(name = "A", host = "a.example.org", username = "token")
    private val brokerB = MqttBroker(name = "B", host = "b.example.org", username = "user", password = "secret")
    private val controllerA = Controller(name = "A", topic = "board", brokerId = brokerA.id)
    private val controllerB = Controller(name = "B", topic = "board", brokerId = brokerB.id)
    private val alpha = Computer(name = "Alpha", controllerId = controllerA.id)
    private val beta = Computer(name = "Beta", controllerId = controllerA.id)
    private val gamma = Computer(name = "Gamma", controllerId = controllerB.id)
    private val catalog = DeviceCatalog(listOf(alpha, beta, gamma), listOf(controllerA, controllerB), listOf(brokerA, brokerB))
    private val nonce = "1".repeat(32)
    private val otherNonce = "2".repeat(32)

    @Test fun migrationPreservesLegacyRouteAndDoesNotGuessSshAssociation() {
        val settings = BrokerSettings("mqtt.example.org", "8883", "token", "", "my-board")
        val profile = SshProfile("my-computer.example.org", "user", "22")
        val migrated = DeviceCatalog.migrate(settings, listOf(profile, profile))

        val legacy = migrated.computers.single { it.protocol == TargetProtocol.LEGACY }
        val controller = migrated.route(legacy)!!

        assertEquals(settings, migrated.mqtt(controller))
        assertEquals("", legacy.mac)
        assertTrue(legacy.wakeReady)
        assertEquals(profile, legacy.ssh)
        assertEquals(1, migrated.computers.size)
        assertEquals(legacy.id, legacy.copy(name = "Renamed").id)
        assertNotNull(migrated.routedReply("$nonce sent", controller.id, controller.id, nonce, legacy.id))
        assertNull(migrated.routedReply(WakeProtocol.envelope(legacy.id, "$nonce sent"),
            controller.id, controller.id, nonce, legacy.id))
    }

    @Test fun migrationHandlesNoBrokerOrNoProfiles() {
        assertEquals(DeviceCatalog(), DeviceCatalog.migrate(null, emptyList()))
        val profile = SshProfile("home", "user", "22")
        val migrated = DeviceCatalog.migrate(null, listOf(profile))

        assertTrue(migrated.computers.isEmpty())
        assertTrue(migrated.controllers.isEmpty())
        assertTrue(migrated.brokers.isEmpty())
        assertEquals(ConnectionKind.entries.toSet(), migrated.connectionProfiles.map { it.kind }.toSet())
        assertTrue(migrated.connectionProfiles.all { it.computerId == null && it.endpoint == profile })
    }

    @Test fun profileImportPreservesEmbeddedAndStandaloneEndpointsForBothProtocols() {
        val embedded = SshProfile("alpha.example.org", "user", "2222")
        val standalone = SshProfile("other.example.org", "backup", "2200")
        val registered = alpha.copy(mac = "00:11:22:33:44:55", synced = true, ssh = embedded)
        val imported = catalog.copy(computers = listOf(registered, beta, gamma))
            .importConnectionProfiles(listOf(embedded, standalone, standalone))

        assertEquals(listOf(registered, beta, gamma), imported.computers)
        assertEquals(4, imported.connectionProfiles.map { it.id }.distinct().size)

        for (kind in ConnectionKind.entries) {
            val profiles = imported.connectionProfiles.filter { it.kind == kind }

            assertEquals(listOf(alpha.id to embedded, null to standalone), profiles.map { it.computerId to it.endpoint })
        }

        val withoutSsh = imported.withConnectionProfiles(imported.connectionProfiles.filter {
            it.kind != ConnectionKind.SSH || it.computerId != alpha.id
        })

        assertNull(withoutSsh.computers.first().ssh)
        assertTrue(withoutSsh.computers.first().sameTarget(registered))
        assertTrue(withoutSsh.computers.first().wakeReady)
        assertTrue(withoutSsh.connectionProfiles.any { it.kind == ConnectionKind.SFTP && it.computerId == alpha.id })
    }

    @Test fun controllersWithSameTopicOnDifferentBrokersRouteIndependently() {
        assertEquals(controllerA, catalog.route(alpha))
        assertEquals(controllerA, catalog.route(beta))
        assertEquals(controllerB, catalog.route(gamma))
        assertEquals("a.example.org", catalog.mqtt(controllerA)?.host)
        assertEquals("b.example.org", catalog.mqtt(controllerB)?.host)
        assertNull(catalog.copy(brokers = listOf(brokerB)).route(alpha))
        assertEquals(controllerB, catalog.copy(brokers = listOf(brokerB)).route(gamma))
    }

    @Test fun acknowledgementsRequireTheExpectedControllerTargetAndNonce() {
        val alphaAck = WakeProtocol.envelope(alpha.id, "$nonce sent")
        val matched = catalog.routedReply(alphaAck, controllerA.id, controllerA.id, nonce, alpha.id)

        assertEquals(WakeProtocol.Reply(nonce, true), matched?.let { WakeProtocol.reply(it.body) })
        assertNull(catalog.routedReply(alphaAck, controllerB.id, controllerA.id, nonce, alpha.id))
        assertNull(catalog.routedReply(alphaAck, controllerA.id, controllerA.id, nonce, beta.id))
        assertNull(catalog.routedReply(alphaAck, controllerA.id, controllerA.id, otherNonce, alpha.id))
        assertNull(catalog.routedReply("$nonce sent", controllerA.id, controllerA.id, nonce, alpha.id))
        assertNull(catalog.routedReply(alphaAck, controllerA.id, controllerA.id, nonce, null))
        assertNull(catalog.copy(computers = listOf(alpha.copy(controllerId = controllerB.id)))
            .routedReply(alphaAck, controllerA.id, controllerA.id, nonce, alpha.id))
    }

    @Test fun targetEditsAreDistinguishedFromDisplayAndSshEdits() {
        val registered = alpha.copy(mac = "00:11:22:33:44:55", synced = true)

        assertFalse(alpha.wakeReady)
        assertTrue(registered.wakeReady)
        assertTrue(registered.sameTarget(registered.copy(name = "Display name", ssh = SshProfile("alpha", "user", "22"))))
        assertFalse(registered.sameTarget(registered.copy(mac = "00:11:22:33:44:66")))
        assertFalse(registered.sameTarget(registered.copy(controllerId = controllerB.id)))
        assertFalse(registered.sameTarget(registered.copy(localIp = "192.168.1.5", probePort = "22")))
    }

    @Test fun malformedAndNegativeAcknowledgementsCannotConfirmMagicPacket() {
        assertNull(WakeProtocol.unwrap("v3 bad $nonce sent"))
        val failed = catalog.routedReply(WakeProtocol.envelope(alpha.id, "$nonce failed"),
            controllerA.id, controllerA.id, nonce, alpha.id)

        assertEquals(WakeProtocol.Reply(nonce, false), failed?.let { WakeProtocol.reply(it.body) })
        val missing = catalog.routedReply(WakeProtocol.envelope(alpha.id, "$nonce missing"),
            controllerA.id, controllerA.id, nonce, alpha.id)

        assertEquals("$nonce missing", missing?.body)
        assertNull(WakeProtocol.reply("$nonce missing"))
    }
}
