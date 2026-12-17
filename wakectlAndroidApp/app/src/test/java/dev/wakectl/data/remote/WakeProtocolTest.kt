package dev.wakectl.data.remote

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class WakeProtocolTest {
    private val id = "a".repeat(32)
    private val session = "b".repeat(32)
    private val now = 1_800_000_000L

    @Test fun commandMatchesFirmwareFormat() {
        val value = WakeProtocol.command(id, session, now)

        assertEquals(76, value.toByteArray().size)
        assertEquals("$id $session 1800000000", value)
    }

    @Test fun presenceExpiresAndOfflineCarriesNoSession() {
        assertEquals(session, WakeProtocol.presence("online $session ${now - 45}", now)?.session)
        assertNull(WakeProtocol.presence("online $session ${now - 46}", now))
        assertNull(WakeProtocol.presence("online $session ${now + 6}", now))
        assertEquals(WakeProtocol.Presence(null, null), WakeProtocol.presence("offline", now))
    }

    @Test fun repliesDoNotRepresentPcState() {
        assertEquals(WakeProtocol.Reply(id, true), WakeProtocol.reply("$id sent"))
        assertEquals(WakeProtocol.Reply(id, false), WakeProtocol.reply("$id failed"))
        assertNull(WakeProtocol.reply("$id online"))
    }

    @Test fun activeProbeMatchesFirmwareAndRejectsAnUnrelatedReply() {
        assertEquals("probe $id $now", WakeProtocol.probe(id, now))
        assertEquals(WakeProtocol.Alive(id, session, now), WakeProtocol.alive("$id alive $session $now", now))
        assertNull(WakeProtocol.alive("$id sent", now))
        assertNull(WakeProtocol.alive("$id alive $session ${now - 46}", now))
        assertNull(WakeProtocol.reply("$id alive $session $now"))
    }

    @Test fun correlatedProbeAcceptsTheBoardsClock() {
        val body = "$id alive $session ${now + 600}"

        assertNull(WakeProtocol.alive(body, now))
        assertEquals(now + 600, WakeProtocol.alive(body, now, expectedId = id)?.lastSeen)
        assertNull(WakeProtocol.alive(body, now, expectedId = "c".repeat(32)))
    }

    @Test fun pcProbeOnlyRecognizesAReportedAddress() {
        assertEquals("probe2 $id $now", WakeProtocol.probe(id, now, includePc = true))
        assertEquals("192.168.1.20", WakeProtocol.alive("$id alive $session $now 192.168.1.20", now)?.pcAddress)
        assertEquals(WakeProtocol.Alive(id, session, now), WakeProtocol.alive("$id alive $session $now unknown", now))
        assertNull(WakeProtocol.alive("$id alive $session $now 192.168.1.256", now))
    }

    @Test fun pairingAuthenticatesTheAdvertisedNetwork() {
        val code = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
        val ssid = "Wakectl-0011223344556677674c3cd5"
        val setup = SetupSession.discover(ssid, code)

        assertEquals("AWP9DUQS", setup?.password)
        assertNull(SetupSession.discover(ssid, "ff".repeat(32)))
    }

    @Test fun discoveryRecognizesAnSsidBeforeTheBoardCodeIsEntered() {
        val ssid = "Wakectl-0011223344556677674c3cd5"

        assertTrue(SetupSession.isSetupNetwork(ssid))
        assertFalse(SetupSession.isSetupNetwork("Wakectl-123ABC"))
        assertNull(SetupSession.discover(ssid, "ABCDEFGH"))
        val code = (0..31).joinToString("") { "%02x".format(it) }
        val grouped = code.uppercase().chunked(8).joinToString("- ")

        assertEquals(code, SetupSession.parsePairingCode("  $grouped "))
        assertEquals(code, SetupSession.parsePairingCode("Ключ привязки для Android: $code"))
        assertEquals(code, SetupSession.parsePairingCode("PAIR INFO $code"))
        assertNull(SetupSession.parsePairingCode("ABCDEFGH"))
        val first = SetupSession.discover(ssid, code)!!
        val second = SetupSession.discover("Wakectl-11223344556677880e6f5ef3", code)!!

        assertNotEquals(first.password, second.password)
    }

    @Test fun setupResponseIsBoundToItsRequest() {
        val setup = SetupSession.discover("Wakectl-0011223344556677674c3cd5",
            (0..31).joinToString("") { "%02x".format(it) })!!
        val request = setup.seal("read".toByteArray())
        val nonce = ByteArray(12) { it.toByte() }
        val responseKey = "fde20f883271142a21fe51e360bdacc96ea12068b7c869d4dea287d2aac16955".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(responseKey, "AES"),
            GCMParameterSpec(128, nonce))
        cipher.updateAAD(request, 0, 12)
        val reply = nonce + cipher.doFinal("saved".toByteArray())

        assertEquals("saved", setup.open(reply, request).decodeToString())
        assertThrows(AEADBadTagException::class.java) {
            setup.open(reply, setup.seal("read".toByteArray()))
        }
        reply[reply.lastIndex] = (reply.last().toInt() xor 1).toByte()

        assertThrows(AEADBadTagException::class.java) { setup.open(reply, request) }
    }

    @Test fun settingsHaveBoundariesAndDoNotPrintSecrets() {
        val config = BrokerSettings("broker.example.org", "443", "phone", "my-secret", "home")

        assertTrue(config.validation().isEmpty())
        assertFalse(config.toString().contains("my-secret"))
        assertEquals(setOf("port", "device"),
            config.copy(port = "65536", device = "home/#").validation().keys)
    }

    @Test fun mqttSettingsAllowAnEmptyPasswordAndRequireAUsername() {
        val config = BrokerSettings("broker.example.org", "8883", "client", "", "home")

        assertTrue(config.validation().isEmpty())
        assertEquals(setOf("username"), config.copy(username = "").validation().keys)
        assertEquals(setOf("password"), config.copy(password = "я".repeat(129)).validation().keys)
        assertEquals(setOf("password"), config.copy(password = "invalid\u0000password").validation().keys)
    }

    @Test fun mqttLengthDecodesMultipleBytes() {
        val encoded = byteArrayOf(0x82.toByte(), 0x01) + ByteArray(130)

        assertEquals(130, MqttSession.readPayload(DataInputStream(ByteArrayInputStream(encoded))).size)
    }

    @Test(expected = IOException::class)
    fun mqttRejectsLargeFrameBeforeAllocating() {
        MqttSession.readPayload(DataInputStream(ByteArrayInputStream(byteArrayOf(0xFF.toByte(), 0x7F))))
    }
}
