package dev.wakectl.data.remote

import java.net.URI
import java.net.URISyntaxException

data class SshProfile(val host: String = "", val username: String = "", val port: String = "22") {
    fun normalized() = SshProfile(host.trim().removeSurrounding("[", "]"), username.trim(), port.trim())

    fun address(scheme: String): String? {
        require(scheme == "ssh" || scheme == "sftp")

        val profile = normalized()
        val number = profile.port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        if (profile.username.isBlank() || profile.host.isBlank() ||
            profile.username.any { it == ':' || it.isISOControl() }) return null

        return try {
            val uri = URI(scheme, profile.username, profile.host, number, null, null, null)
            uri.takeIf { it.host != null && it.port == number && it.rawPath.isNullOrEmpty() &&
                it.rawQuery == null && it.rawFragment == null }?.toASCIIString()
        } catch (_: URISyntaxException) {
            null
        }
    }
}
