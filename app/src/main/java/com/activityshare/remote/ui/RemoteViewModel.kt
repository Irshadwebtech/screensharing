package com.activityshare.remote.ui

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.activityshare.remote.data.TrustedDeviceStore
import com.activityshare.remote.model.DiscoveredDevice
import com.activityshare.remote.model.GlobalNavAction
import com.activityshare.remote.model.QualityPreset
import com.activityshare.remote.model.TrustedDevice
import com.activityshare.remote.network.NsdDiscoveryManager
import com.activityshare.remote.network.RemoteViewerClient
import com.activityshare.remote.network.ViewerSessionUiState
import com.activityshare.remote.protocol.WireProtocol
import com.activityshare.remote.service.HostSessionUiState
import com.activityshare.remote.service.RemoteControlAccessibilityService
import com.activityshare.remote.service.ScreenShareService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

data class PendingPinPrompt(
    val hostAddress: String,
    val port: Int,
    val deviceName: String,
    val deviceId: String? = null
)

data class MainDashboardState(
    val localDeviceId: String = "",
    val localDeviceName: String = "",
    val firebaseDatabaseUrl: String = "",
    val accessibilityEnabled: Boolean = false,
    val autoConnectOnLaunch: Boolean = false,
    val autoAcceptTrusted: Boolean = true,
    val qualityPreset: QualityPreset = QualityPreset.BALANCED,
    val trustedDevices: List<TrustedDevice> = emptyList(),
    val pendingPinPrompt: PendingPinPrompt? = null
)

class RemoteViewModel(application: Application) : AndroidViewModel(application) {

    private val store = TrustedDeviceStore(application)
    private val nsdManager = NsdDiscoveryManager(
        context = application,
        localDeviceId = store.getLocalDeviceId(),
        isDevicePaired = { store.findTrustedDevice(it) != null }
    )
    private val viewerClient = RemoteViewerClient(store)

    val hostState: StateFlow<HostSessionUiState> = ScreenShareService.hostState
    val viewerState: StateFlow<ViewerSessionUiState> = viewerClient.state
    val discoveredDevices: StateFlow<List<DiscoveredDevice>> = nsdManager.discoveredDevices

    private val _dashboard = MutableStateFlow(loadDashboardState())
    val dashboard: StateFlow<MainDashboardState> = _dashboard.asStateFlow()

    private var didAttemptAutoConnect = false

    init {
        nsdManager.startDiscovery()
        observeAutoConnect()
        observeViewerChanges()
    }

    private fun observeAutoConnect() {
        // 1. Auto-connect locally if discovered on Wi-Fi
        viewModelScope.launch {
            nsdManager.discoveredDevices.collectLatest { devices ->
                if (didAttemptAutoConnect) return@collectLatest
                if (!store.isAutoConnectOnLaunch()) return@collectLatest
                if (hostState.value.isSharing || viewerState.value.isConnected || viewerState.value.isConnecting) {
                    return@collectLatest
                }
                val lastId = store.getLastConnectedDeviceId()
                val target = devices.firstOrNull { it.isPaired && (lastId == null || it.deviceId == lastId) }
                    ?: devices.firstOrNull { it.isPaired }
                if (target != null) {
                    didAttemptAutoConnect = true
                    connectOneTap(target)
                }
            }
        }

        // 2. Fallback to Internet Zero-Click Auto-Connect after brief Wi-Fi window
        viewModelScope.launch {
            if (!store.isAutoConnectOnLaunch()) return@launch
            delay(1_800L)
            if (didAttemptAutoConnect) return@launch
            if (hostState.value.isSharing || viewerState.value.isConnected || viewerState.value.isConnecting) {
                return@launch
            }
            val fbUrl = store.getFirebaseDatabaseUrl()
            if (fbUrl.isBlank()) return@launch
            val lastId = store.getLastConnectedDeviceId()
            val internetTrusted = store.getTrustedDevices().let { list ->
                list.firstOrNull { it.supportsInternet && (lastId == null || it.deviceId == lastId) }
                    ?: list.firstOrNull { it.supportsInternet }
            }
            if (internetTrusted != null) {
                didAttemptAutoConnect = true
                connectInternet(internetTrusted.deviceId, pinOverride = null)
            }
        }
    }

    private fun observeViewerChanges() {
        viewModelScope.launch {
            viewerClient.state.collectLatest { state ->
                if (state.isConnected) {
                    _dashboard.value = loadDashboardState(_dashboard.value.pendingPinPrompt)
                    nsdManager.refreshPairingFlags()
                }
            }
        }
    }

    fun refreshState() {
        _dashboard.value = loadDashboardState(_dashboard.value.pendingPinPrompt)
        nsdManager.refreshPairingFlags()
    }

    fun restartDiscovery() {
        nsdManager.startDiscovery()
    }

    fun connectOneTap(device: DiscoveredDevice) {
        val trusted = store.findTrustedDevice(device.deviceId)
        if (trusted != null) {
            viewerClient.connect(
                hostAddress = device.hostAddress,
                port = device.port,
                knownDeviceId = device.deviceId
            )
        } else {
            _dashboard.value = _dashboard.value.copy(
                pendingPinPrompt = PendingPinPrompt(
                    hostAddress = device.hostAddress,
                    port = device.port,
                    deviceName = device.name,
                    deviceId = device.deviceId
                )
            )
        }
    }

    fun connectTrustedQuick(trusted: TrustedDevice) {
        val liveMatch = discoveredDevices.value.firstOrNull { it.deviceId == trusted.deviceId }
        if (liveMatch != null) {
            viewerClient.connect(
                hostAddress = liveMatch.hostAddress,
                port = liveMatch.port,
                knownDeviceId = trusted.deviceId
            )
            return
        }
        val fbUrl = store.getFirebaseDatabaseUrl()
        if (trusted.supportsInternet && fbUrl.isNotBlank()) {
            connectInternet(trusted.deviceId, pinOverride = null)
            return
        }
        if (trusted.lastHost.isNotBlank()) {
            viewerClient.connect(
                hostAddress = trusted.lastHost,
                port = trusted.lastPort,
                knownDeviceId = trusted.deviceId
            )
        }
    }

    fun connectInternet(hostDeviceId: String, pinOverride: String? = null) {
        val fbUrl = store.getFirebaseDatabaseUrl()
        viewerClient.connectViaInternet(
            firebaseUrl = fbUrl,
            hostDeviceId = hostDeviceId,
            pinOverride = pinOverride
        )
    }

    fun submitPin(pin: String) {
        val prompt = _dashboard.value.pendingPinPrompt ?: return
        _dashboard.value = _dashboard.value.copy(pendingPinPrompt = null)
        viewerClient.connect(
            hostAddress = prompt.hostAddress,
            port = prompt.port,
            knownDeviceId = prompt.deviceId,
            pinOverride = pin
        )
    }

    fun dismissPinPrompt() {
        _dashboard.value = _dashboard.value.copy(pendingPinPrompt = null)
    }

    fun connectManual(hostAddress: String, portText: String, pin: String) {
        val port = portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: WireProtocol.DEFAULT_PORT
        viewerClient.connect(
            hostAddress = hostAddress.trim(),
            port = port,
            pinOverride = pin.trim()
        )
    }

    fun disconnectViewer() {
        viewerClient.disconnect()
    }

    fun sendTap(xNorm: Float, yNorm: Float) {
        viewerClient.sendTap(xNorm, yNorm)
    }

    fun sendSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        viewerClient.sendSwipe(x1, y1, x2, y2, durationMs)
    }

    fun sendGlobalAction(action: GlobalNavAction) {
        viewerClient.sendGlobalAction(action)
    }

    fun stopHostSharing() {
        ScreenShareService.stop(getApplication())
    }

    fun setLocalDeviceName(name: String) {
        store.setLocalDeviceName(name)
        _dashboard.value = loadDashboardState(_dashboard.value.pendingPinPrompt)
    }

    fun setFirebaseDatabaseUrl(url: String) {
        store.setFirebaseDatabaseUrl(url)
        _dashboard.value = loadDashboardState(_dashboard.value.pendingPinPrompt)
    }

    fun setAutoConnectOnLaunch(enabled: Boolean) {
        store.setAutoConnectOnLaunch(enabled)
        _dashboard.value = loadDashboardState(_dashboard.value.pendingPinPrompt)
    }

    fun setAutoAcceptTrusted(enabled: Boolean) {
        store.setAutoAcceptTrusted(enabled)
        _dashboard.value = loadDashboardState(_dashboard.value.pendingPinPrompt)
    }

    fun setQualityPreset(preset: QualityPreset) {
        store.setQualityPreset(preset)
        _dashboard.value = loadDashboardState(_dashboard.value.pendingPinPrompt)
    }

    fun forgetTrustedDevice(deviceId: String) {
        store.removeTrustedDevice(deviceId)
        nsdManager.refreshPairingFlags()
        _dashboard.value = loadDashboardState(_dashboard.value.pendingPinPrompt)
    }

    fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        getApplication<Application>().startActivity(intent)
    }

    private fun loadDashboardState(pendingPinPrompt: PendingPinPrompt? = null): MainDashboardState {
        return MainDashboardState(
            localDeviceId = store.getLocalDeviceId(),
            localDeviceName = store.getLocalDeviceName(),
            firebaseDatabaseUrl = store.getFirebaseDatabaseUrl(),
            accessibilityEnabled = RemoteControlAccessibilityService.isEnabled(),
            autoConnectOnLaunch = store.isAutoConnectOnLaunch(),
            autoAcceptTrusted = store.isAutoAcceptTrusted(),
            qualityPreset = store.getQualityPreset(),
            trustedDevices = store.getTrustedDevices(),
            pendingPinPrompt = pendingPinPrompt
        )
    }

    override fun onCleared() {
        nsdManager.stopDiscovery()
        viewerClient.disconnect()
        super.onCleared()
    }
}
