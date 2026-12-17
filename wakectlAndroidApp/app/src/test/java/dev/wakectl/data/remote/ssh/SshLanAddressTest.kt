package dev.wakectl.data.remote.ssh

import org.junit.Assert.*
import org.junit.Test

class SshLanAddressTest {
    private val interfaces = """
        2: enp3s0    inet 192.168.1.50/24 brd 192.168.1.255 scope global enp3s0
        2: enp3s0    inet 192.168.1.51/24 brd 192.168.1.255 scope global secondary enp3s0
        3: tailscale0    inet 100.64.1.2/32 scope global tailscale0
        4: docker0    inet 172.17.0.1/16 brd 172.17.255.255 scope global docker0
        2: enp3s0: <BROADCAST,MULTICAST,UP,LOWER_UP> \    link/ether aa:bb:cc:dd:ee:ff brd ff:ff:ff:ff:ff:ff
        3: tailscale0: <POINTOPOINT,UP,LOWER_UP> \    link/none
        4: docker0: <BROADCAST,MULTICAST,UP> \    link/ether 02:42:aa:bb:cc:dd brd ff:ff:ff:ff:ff:ff
    """.trimIndent()

    @Test fun prefersConfiguredAddressOnTheMatchingMacOverTheVpnPeer() {
        assertEquals("192.168.1.51",
            selectSshLanAddress(interfaces, "AA:BB:CC:DD:EE:FF", "192.168.1.51", "100.64.1.2"))
    }

    @Test fun canDiscoverAnAddressOnTheKnownMacWithoutAConfiguredAddress() {
        val singleAddress = interfaces.lineSequence().filterNot { "192.168.1.51/" in it }.joinToString("\n")

        assertEquals("192.168.1.50",
            selectSshLanAddress(singleAddress, "aa:bb:cc:dd:ee:ff", "", "100.64.1.2"))
    }

    @Test fun verifiesDirectSshAgainstTheHostInterfaces() {
        assertEquals("192.168.1.50", selectSshLanAddress(interfaces, "", "", "192.168.1.50"))
        assertNull(selectSshLanAddress(interfaces, "", "", "100.64.1.2"))
        assertNull(selectSshLanAddress(interfaces, "aa:bb:cc:dd:ee:ff", "", "100.64.1.2"))
        assertNull(selectSshLanAddress(interfaces, "11:22:33:44:55:66", "", "192.168.1.50"))
    }

    @Test fun findsTheOnlyHardwareAddressBeforeControllerSync() {
        val withPhysicalInterface = interfaces.lineSequence().filterNot { "192.168.1.51/" in it }.joinToString("\n") +
            "\nWAKCTL_PHYSICAL 2"

        assertEquals("192.168.1.50", selectSshLanAddress(withPhysicalInterface, "", "", "100.64.1.2"))
        assertNull(selectSshLanAddress(interfaces + "\nWAKCTL_PHYSICAL 2", "", "", "100.64.1.2"))
    }

    @Test fun acceptsConfiguredAddressVerifiedOnTheHostEvenIfTheInterfaceMacHasChanged() {
        assertEquals("192.168.1.50",
            selectSshLanAddress(interfaces, "11:22:33:44:55:66", "192.168.1.50", "100.64.1.2"))
    }
}
