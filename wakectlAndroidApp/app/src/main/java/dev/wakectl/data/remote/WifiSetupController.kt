package dev.wakectl.data.remote

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.wakectl.data.local.BrokerPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import javax.inject.Inject

data class ControllerState(
    val loadingPairingCode: Boolean = false,
    val connecting: Boolean = false,
    val accessPoint: String? = null,
    val accessPassword: String? = null,
    val config: JSONObject? = null,
    val targetSlots: Int = 0,
    val saving: Boolean = false,
    val paired: Boolean = false,
    val message: String? = null,
) {
    override fun toString() = "ControllerState([redacted])"
}

class WifiSetupController @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val preferences: BrokerPreferences,
) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val wifi = context.getSystemService(WifiManager::class.java)
    private val location = context.getSystemService(LocationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val state = MutableStateFlow(ControllerState())
    val uiState = state.asStateFlow()
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var network: Network? = null
    private var session: SetupSession? = null
    private var challenge: String? = null
    private var job: Job? = null
    private var pairingCode: String? = null
    private var hasScopedPairingCode = false
    private var setupNetworks = emptyList<String>()

    private var pairingController: String? = null

    fun selectController(id: String, legacy: Boolean) {
        leave()
        state.value = ControllerState(loadingPairingCode = true)
        pairingController = id

        job = scope.launch {
            val (code, scoped) = withContext(Dispatchers.IO) {
                runCatching {
                    val saved = preferences.loadPairingCode(id)
                    (saved ?: if (legacy) preferences.loadPairingCode() else null) to (saved != null)
                }.getOrDefault(null to false)
            }
            pairingCode = code
            hasScopedPairingCode = scoped
            state.update { it.copy(loadingPairingCode = false, paired = code != null) }
        }
    }

    val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val wifiEnabled get() = wifi?.isWifiEnabled == true
    val permissions: Array<String>
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.NEARBY_WIFI_DEVICES)
        else arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)

    fun allowed() = permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun scan(code: String) {
        // Scanning replaces the current job. Wait for the saved code before it can cancel that read.
        if (state.value.loadingPairingCode || pairingController == null) return
        if (!supported) return show("Local setup requires Android 10 or later")
        if (!allowed()) return show("Allow precise location and Wi-Fi permissions to find the ESP32")
        if (!wifiEnabled) return show("Enable Wi-Fi on your phone")
        if (location?.isLocationEnabled != true) return show("Enable Location to let Android scan for the setup network")

        val key = pairingKey(code)
        val wifi = wifi ?: return show("Wi-Fi is unavailable")

        cancelOperation()
        state.value = ControllerState(connecting = true, paired = pairingCode != null,
            message = "Hold BOOT for two seconds · searching for the ESP32")

        job = scope.launch {
            try {
                val started = SystemClock.elapsedRealtime()
                repeat(36) { tick ->
                    if (tick % 12 == 0) wifi.startScan()
                    val visible = wifi.scanResults.asSequence()
                        .filter { it.timestamp / 1000 >= started - 10_000 && SetupSession.isSetupNetwork(it.SSID) }
                        .sortedByDescending { it.timestamp }
                        .map { it.SSID }
                        .distinct()
                        .toList()

                    if (visible.isNotEmpty()) {
                        setupNetworks = visible
                        val found = findSession(key)
                        if (found != null || key == null || tick >= 5) {
                            showNetwork(found, code)
                            return@launch
                        }
                    }

                    delay(1_000)
                }

                finish("Setup network not found. Hold BOOT, then try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                finish("Android could not scan for the ESP32")
            }
        }
    }

    fun updatePairingInput(code: String) {
        if (setupNetworks.isNotEmpty() && !state.value.connecting && callback == null)
            showNetwork(findSession(pairingKey(code)), code)
    }

    fun connect(code: String) {
        if (state.value.connecting || state.value.config != null) return

        val key = pairingKey(code) ?: return
        val found = findSession(key) ?: return

        try {
            requestNetwork(found, key)
        } catch (_: RuntimeException) {
            finish("Android could not start a local Wi-Fi connection. Scan again to retry.")
        }
    }

    private fun pairingKey(input: String) =
        if (input.isBlank()) pairingCode else SetupSession.parsePairingCode(input)

    private fun findSession(key: String?) =
        key?.let { code -> setupNetworks.firstNotNullOfOrNull { SetupSession.discover(it, code) } }

    private fun showNetwork(found: SetupSession?, input: String) {
        val message = when {
            found != null -> "ESP32 setup network found. Select Connect to ESP32."
            pairingKey(input) != null -> "Setup network found. The pairing code does not match it. Check the code or scan again."
            input.trim().length == 8 -> "Setup network found. That is an eight-character password. Paste the 64-character board pairing code."
            else -> "Setup network found. Paste the 64-character board pairing code to reveal its Wi-Fi password."
        }
        state.update { it.copy(connecting = false, accessPoint = found?.ssid ?: setupNetworks.first(),
            accessPassword = found?.password, message = message) }
    }

    private fun requestNetwork(found: SetupSession, code: String) {
        val controllerId = pairingController ?: return
        val connectivity = manager ?: return finish("Wi-Fi is unavailable")
        session = found
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(WifiNetworkSpecifier.Builder().setSsid(found.ssid)
                .setWpa2Passphrase(found.password).build())
            .build()

        val listener = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(link: Network) {
                if (callback !== this || network == link) return

                network = link

                state.update { it.copy(message = "Authenticating the ESP32") }

                job = scope.launch {
                    try {
                        val response = exchange(link, found, JSONObject().put("read", true))
                        challenge = response.getString("challenge")
                        val config = response.getJSONObject("config")
                        var message = "ESP32 configuration received"

                        if (pairingCode != code || !hasScopedPairingCode) {
                            try {
                                // The active controller may change before the disk write runs.
                                withContext(Dispatchers.IO) { preferences.savePairingCode(code, controllerId) }
                                pairingCode = code
                                hasScopedPairingCode = true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                message = "ESP32 connected. Android could not remember the pairing code."
                            }
                        }

                        state.update { it.copy(connecting = false, config = config, targetSlots = response.optInt("targetSlots").coerceIn(0, 8),
                            paired = pairingCode != null, message = message) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        finish("Could not verify the ESP32. Reopen setup and try again.")
                    }
                }
            }

            override fun onLost(link: Network) {
                if (callback !== this || network != link) return

                if (state.value.saving) {
                    releaseNetwork()
                    state.update { it.copy(accessPoint = null, accessPassword = null) }
                } else finish("Setup network disconnected or timed out")
            }

            override fun onUnavailable() {
                if (callback === this) finish("Setup network unavailable or the connection was declined")
            }
        }
        callback = listener
        state.update { it.copy(connecting = true, accessPoint = found.ssid, accessPassword = found.password,
            message = "Confirm the local Wi-Fi connection in Android") }
        connectivity.requestNetwork(request, listener, main, 30_000)
    }

    fun save(config: JSONObject, onSaved: () -> Unit) {
        val link = network ?: return
        val credentials = session ?: return
        val proof = challenge ?: return
        if (state.value.saving) return

        state.update { it.copy(saving = true, message = "Saving configuration…") }

        job = scope.launch {
            try {
                val response = exchange(link, credentials, JSONObject().put("challenge", proof).put("config", config))
                when (response.getString("result")) {
                    "saved" -> {
                        finish("Configuration saved. ESP32 is restarting.")
                        onSaved()
                    }
                    "invalid" -> show("ESP32 rejected the configuration. Check the fields.")
                    else -> show("ESP32 could not save the configuration")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (network == null) finish("Save could not be confirmed. Reconnect and read the settings.")
                else show("Save could not be confirmed. Check the connection.")
            } finally {
                if (network == null) state.update { it.copy(config = null) }
                state.update { it.copy(saving = false) }
            }
        }
    }

    private suspend fun exchange(link: Network, session: SetupSession, data: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            // Route this request over the ESP32 access point even while Android prefers mobile data.
            val client = link.openConnection(URL("http://192.168.4.1/setup"), Proxy.NO_PROXY) as HttpURLConnection
            try {
                client.instanceFollowRedirects = false
                client.connectTimeout = 3000
                client.readTimeout = 3500
                client.requestMethod = "POST"
                client.doOutput = true

                val body = session.seal(data.toString().toByteArray())
                client.setFixedLengthStreamingMode(body.size)
                client.setRequestProperty("Content-Type", "application/octet-stream")
                client.outputStream.use { it.write(body) }

                if (client.responseCode != 200) throw IOException("ESP32 setup request rejected")

                val response = client.inputStream.use { input ->
                    val result = ByteArrayOutputStream()
                    val buffer = ByteArray(512)

                    while (true) {
                        val size = input.read(buffer)
                        if (size == -1) break
                        if (result.size() + size > 2332) throw IOException("Setup response too large")

                        result.write(buffer, 0, size)
                    }

                    result.toByteArray()
                }

                JSONObject(String(session.open(response, body), Charsets.UTF_8))
            } finally {
                client.disconnect()
            }
        }

    private fun releaseNetwork() {
        val previous = callback
        callback = null
        network = null
        session = null
        setupNetworks = emptyList()
        challenge = null

        if (previous != null) runCatching { manager?.unregisterNetworkCallback(previous) }
    }

    private fun finish(message: String) {
        releaseNetwork()
        state.value = ControllerState(paired = pairingCode != null, message = message)
    }

    fun leave() {
        cancelOperation()
        pairingController = null
        pairingCode = null
        hasScopedPairingCode = false
        state.value = ControllerState()
    }

    private fun cancelOperation() {
        job?.cancel()
        job = null
        releaseNetwork()
    }

    private fun show(message: String) = state.update { it.copy(message = message) }
}
