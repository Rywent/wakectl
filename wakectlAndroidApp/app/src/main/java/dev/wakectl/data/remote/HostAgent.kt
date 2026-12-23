package dev.wakectl.data.remote

import android.security.NetworkSecurityPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI

internal object HostAgent {
    private const val SystemPath = "/api/system"
    private const val MonitoringPath = "/api/monitoring"
    private const val MaxResponseBytes = 512 * 1024

    class ResponseException(message: String, val status: Int? = null) : IOException(message)

    fun addressError(address: String): String? {
        if (address.isBlank()) return null
        val uri = endpoint(address) ?: return "Enter an HTTP or HTTPS address with an optional port."
        if (uri.scheme == "http" && !NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(uri.host))
            return "Use an HTTPS address on this build."
        return null
    }

    suspend fun readSystem(address: String): JSONObject = read(address, SystemPath)

    suspend fun readMonitoring(address: String): JSONObject = read(address, MonitoringPath)

    private suspend fun read(address: String, path: String): JSONObject = withContext(Dispatchers.IO) {
        val url = requireNotNull(endpoint(address)).resolve(path).toURL()
        val connection = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 8_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")

            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK)
                throw ResponseException("HostAgent returned HTTP $status.", status)

            val response = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val chunk = ByteArray(8192)
                while (true) {
                    ensureActive()
                    val count = input.read(chunk)
                    if (count < 0) break
                    if (response.size() + count > MaxResponseBytes)
                        throw ResponseException("The system information response is too large.")
                    response.write(chunk, 0, count)
                }
            }
            JSONObject(response.toByteArray().decodeToString())
        } finally {
            connection.disconnect()
        }
    }

    private fun endpoint(address: String): URI? {
        val uri = runCatching { URI(address.trim()) }.getOrNull() ?: return null
        if (uri.scheme !in listOf("https", "http") || uri.host.isNullOrEmpty() ||
            uri.port != -1 && uri.port !in 1..65535 || uri.userInfo != null ||
            uri.rawQuery != null || uri.rawFragment != null || uri.rawPath !in listOf("", "/", SystemPath, "$SystemPath/"))
            return null

        return uri.resolve(SystemPath)
    }
}
