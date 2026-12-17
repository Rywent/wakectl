package dev.wakectl.presentation.screens.controller

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.wakectl.data.remote.WifiSetupController
import javax.inject.Inject
import org.json.JSONObject

@HiltViewModel
class ControllerViewModel @Inject constructor(private val controller: WifiSetupController) : ViewModel() {
    val uiState = controller.uiState
    val permissions get() = controller.permissions
    val supported get() = controller.supported
    val wifiEnabled get() = controller.wifiEnabled

    fun allowed() = controller.allowed()
    fun scan(code: String) = controller.scan(code)
    fun updatePairingInput(code: String) = controller.updatePairingInput(code)
    fun connect(code: String) = controller.connect(code)
    fun selectController(id: String, legacy: Boolean) = controller.selectController(id, legacy)
    fun save(config: JSONObject, onSaved: () -> Unit) = controller.save(config, onSaved)
    fun leave() = controller.leave()

    override fun onCleared() = controller.leave()
}
