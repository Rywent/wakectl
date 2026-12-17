package dev.wakectl.data.remote.ssh

import dev.wakectl.data.remote.validLanAddress

private val ipv4Line = Regex("""^(\d+):\s+\S+\s+inet\s+(\S+)/\d+\b""")
private val ethernetLine = Regex("""^(\d+):\s+.+\blink/ether\s+([0-9a-f]{2}(?::[0-9a-f]{2}){5})\b""", RegexOption.IGNORE_CASE)
private val physicalLine = Regex("""^WAKCTL_PHYSICAL (\d+)$""")

// Linux exposes a device link for hardware-backed interfaces, unlike ordinary tunnels and bridges.
internal val sshLanCommand = """
    ip -o -4 address show scope global up && ip -o link show up && sh -c '
    for path in /sys/class/net/*; do
        if [ -e "${'$'}path/device" ] && read -r index < "${'$'}path/ifindex"; then
            printf "WAKCTL_PHYSICAL %s\n" "${'$'}index"
        fi
    done'
""".trimIndent()

internal fun selectSshLanAddress(output: String, mac: String, configured: String, sshPeer: String?): String? {
    val interfaces = output.lineSequence().mapNotNull { ethernetLine.find(it) }
        .associate { it.groupValues[1] to it.groupValues[2] }
    val physical = output.lineSequence().mapNotNull { physicalLine.matchEntire(it)?.groupValues?.get(1) }.toSet()
    val addresses = output.lineSequence().mapNotNull { ipv4Line.find(it) }.mapNotNull { match ->
        val (index, address) = match.destructured
        if (index in interfaces && validLanAddress(address) && address.substringBefore('.').toIntOrNull() != 127)
            index to address else null
    }.toList()
    val matchingMac = addresses.filter { (index, _) -> interfaces[index].equals(mac, ignoreCase = true) }
        .map { it.second }.distinct()
    if (matchingMac.isNotEmpty()) return when {
        configured in matchingMac -> configured
        sshPeer in matchingMac -> sshPeer
        else -> matchingMac.singleOrNull()
    }

    val ethernetAddresses = addresses.map { it.second }
    if (configured in ethernetAddresses) return configured

    val physicalAddresses = addresses.filter { it.first in physical }.map { it.second }.distinct()
    if (sshPeer in physicalAddresses) return sshPeer
    if (physicalAddresses.isNotEmpty()) return physicalAddresses.singleOrNull()

    if (mac.isNotBlank()) return null

    return sshPeer?.takeIf { it in ethernetAddresses }
}
