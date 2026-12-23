package dev.wakectl.presentation.screens.hosts

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.wakectl.data.local.CachedHostSystem
import dev.wakectl.data.local.HostSystemCache
import dev.wakectl.data.remote.HostAgent
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import javax.inject.Inject
import javax.net.ssl.SSLException

internal data class HostSystemSnapshot(
    val details: SystemDetails,
    val address: String,
    val fetchedAt: Long,
)

internal data class HostSystemState(
    val snapshot: HostSystemSnapshot? = null,
    val loading: Boolean = true,
    val message: String? = null,
)

@HiltViewModel
internal class HostSystemViewModel @Inject constructor(private val cache: HostSystemCache) : ViewModel() {
    private val currentState = MutableStateFlow(HostSystemState())
    val state = currentState.asStateFlow()
    private var target: Pair<String, String>? = null
    private var loadJob: Job? = null

    fun open(computerId: String, address: String) {
        val nextTarget = computerId to address
        if (nextTarget == target) return
        target = nextTarget
        loadJob?.cancel()
        currentState.value = HostSystemState()
        loadJob = viewModelScope.launch {
            val saved = try {
                cache.read(computerId)?.let {
                    HostSystemSnapshot(decodeSystemInformation(JSONObject(it.payload)), it.address, it.fetchedAt)
                }
            } catch (_: SQLException) {
                currentState.update { it.copy(message = "Could not read the offline copy.") }
                null
            } catch (_: JSONException) {
                currentState.update { it.copy(message = "The offline copy could not be read.") }
                null
            }

            val fetch = address.isNotBlank() && HostAgent.addressError(address) == null && saved?.address != address
            currentState.update { it.copy(snapshot = saved, loading = fetch) }
            if (fetch) fetchSystem(computerId, address)
        }
    }

    fun refresh() {
        val (computerId, address) = target ?: return
        if (currentState.value.loading || address.isBlank() || HostAgent.addressError(address) != null) return
        currentState.update { it.copy(loading = true, message = null) }
        loadJob = viewModelScope.launch { fetchSystem(computerId, address) }
    }

    private suspend fun fetchSystem(computerId: String, address: String) {
        val json: JSONObject
        val details: SystemDetails
        try {
            json = HostAgent.readSystem(address)
            details = decodeSystemInformation(json)
        } catch (_: SocketTimeoutException) {
            return showFailure("HostAgent timed out. Check that the computer is awake and try again.")
        } catch (_: SSLException) {
            return showFailure("The secure connection to HostAgent failed. Check the address and certificate.")
        } catch (_: JSONException) {
            return showFailure("HostAgent returned invalid system information.")
        } catch (e: HostAgent.ResponseException) {
            return showFailure(e.message ?: "HostAgent returned an error.")
        } catch (_: IOException) {
            return showFailure("Could not reach HostAgent. Check the address and your LAN or NetBird connection.")
        }

        val fetchedAt = System.currentTimeMillis()
        val message = try {
            cache.save(computerId, CachedHostSystem(address, json.toString(), fetchedAt))
            null
        } catch (_: SQLException) {
            "Could not save an offline copy."
        }
        currentState.value = HostSystemState(HostSystemSnapshot(details, address, fetchedAt), false, message)
    }

    private fun showFailure(message: String) {
        currentState.update { it.copy(loading = false, message = message) }
    }
}
