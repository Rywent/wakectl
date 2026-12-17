package dev.wakectl.data.remote

import java.util.UUID

data class BrokerSettings(
    val host: String = "",
    val port: String = "8883",
    val username: String = "",
    val password: String = "",
    val device: String = "",
) {
    fun validation(): Map<String, String> = buildMap {
        if (host.length !in 1..253 || !host.split('.').all { dnsLabel.matches(it) })
            put("host", "Enter a DNS hostname without a scheme or port")

        if (port.toIntOrNull() !in 1..65535) put("port", "Expected 1–65535")

        if (username.isBlank() || username.toByteArray().size > 128 || '\u0000' in username)
            put("username", "Enter a username of up to 128 UTF-8 bytes")

        if (password.toByteArray().size > 256 || '\u0000' in password)
            put("password", "Use up to 256 UTF-8 bytes")

        if (!deviceId.matches(device)) put("device", "Use 1–48 letters, digits, underscores or dashes")
    }

    override fun toString() = "BrokerSettings([redacted])"

    companion object {
        private val dnsLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
        private val deviceId = Regex("[A-Za-z0-9_-]{1,48}")
    }
}

object WakeProtocol {
    private val idPattern = Regex("[0-9a-f]{32}")
    const val PRESENCE_TTL = 45L
    const val PC_STATUS_TTL = 30L

    data class Presence(val session: String?, val lastSeen: Long?)
    data class Reply(val id: String, val sent: Boolean)
    data class Alive(val id: String, val session: String, val lastSeen: Long, val pcAddress: String? = null)
    data class Envelope(val target: String?, val body: String)

    fun envelope(target: String?, body: String): String {
        if (target == null) return body
        require(idPattern.matches(target))
        return "v3 $target $body"
    }

    fun unwrap(payload: String): Envelope? {
        if (!payload.startsWith("v3 ")) return Envelope(null, payload)

        val parts = payload.split(' ', limit = 3)
        if (parts.size != 3 || !idPattern.matches(parts[1]) || parts[2].isEmpty()) return null

        return Envelope(parts[1], parts[2])
    }

    fun presence(body: String, now: Long): Presence? {
        if (body == "offline") return Presence(null, null)

        val fields = body.split(' ')
        if (fields.size != 3 || fields[0] != "online" || !idPattern.matches(fields[1])) return null

        val time = fields[2].toLongOrNull() ?: return null
        if (time !in now - PRESENCE_TTL..now + 5) return null

        return Presence(fields[1], time)
    }

    fun reply(body: String): Reply? {
        val fields = body.split(' ')
        if (fields.size != 2 || !idPattern.matches(fields[0]) || fields[1] !in setOf("sent", "failed")) return null
        return Reply(fields[0], fields[1] == "sent")
    }

    fun newId() = UUID.randomUUID().toString().replace("-", "")

    fun probe(id: String, now: Long, includePc: Boolean = false): String {
        require(idPattern.matches(id) && now in 1_000_000_000L..9_999_999_999L)
        return "${if (includePc) "probe2" else "probe"} $id $now"
    }

    fun alive(body: String, now: Long, expectedId: String? = null): Alive? {
        val fields = body.split(' ')
        if (fields.size !in 4..5 || !idPattern.matches(fields[0]) || fields[1] != "alive") return null
        if (!idPattern.matches(fields[2]) || (expectedId != null && fields[0] != expectedId)) return null

        val remoteTime = fields[3].takeIf { it.length == 10 && it.all { c -> c in '0'..'9' } }?.toLongOrNull() ?: return null
        if (remoteTime <= 1_700_000_000L || (expectedId == null && remoteTime !in now - PRESENCE_TTL..now + 5)) return null

        val pcAddress = fields.getOrNull(4)?.takeUnless { it == "unknown" }

        if (pcAddress != null) {
            val octets = pcAddress.split('.')
            if (octets.size != 4 || octets.any { it.isEmpty() || it.length > 3 ||
                    it.any { digit -> digit !in '0'..'9' } || it.toIntOrNull() !in 0..255 }) return null
        }

        return Alive(fields[0], fields[2], remoteTime, pcAddress)
    }

    fun command(id: String, session: String, now: Long): String {
        require(idPattern.matches(id) && idPattern.matches(session) && now in 1_000_000_000L..9_999_999_999L)
        return "$id $session $now"
    }
}
