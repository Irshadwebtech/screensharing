package com.activityshare.remote.network

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.activityshare.remote.data.TrustedDeviceStore
import com.activityshare.remote.model.GlobalNavAction
import com.activityshare.remote.model.RemoteCommand
import com.activityshare.remote.model.TrustedDevice
import com.activityshare.remote.protocol.WireProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference

data class ViewerSessionUiState(
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val connectedHostName: String = "",
    val remoteTouchEnabled: Boolean = false,
    val remoteWidth: Int = 720,
    val remoteHeight: Int = 1280,
    val currentFrame: Bitmap? = null,
    val needsPinForHost: String? = null,
    val errorMessage: String? = null
)

class RemoteViewerClient(
    private val store: TrustedDeviceStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeSocket = AtomicReference<Socket?>(null)
    private val activeOut = AtomicReference<DataOutputStream?>(null)
    private var connectionJob: Job? = null

    private val _state = MutableStateFlow(ViewerSessionUiState())
    val state: StateFlow<ViewerSessionUiState> = _state.asStateFlow()

    fun connect(
        hostAddress: String,
        port: Int,
        knownDeviceId: String? = null,
        pinOverride: String? = null
    ) {
        disconnect(clearError = true)
        val trusted = knownDeviceId?.let { store.findTrustedDevice(it) }
        val credential = pinOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: trusted?.pairingSecret
            ?: ""

        if (credential.isEmpty()) {
            _state.value = ViewerSessionUiState(
                needsPinForHost = hostAddress,
                errorMessage = "Enter the 6-digit pairing PIN shown on your other phone (only needed the first time)."
            )
            return
        }

        _state.value = ViewerSessionUiState(isConnecting = true)

        connectionJob = scope.launch {
            runCatching {
                val socket = Socket()
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(hostAddress, port), 5_000)
                activeSocket.set(socket)

                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                activeOut.set(output)

                WireProtocol.writeClientAuth(
                    output,
                    WireProtocol.ClientAuthRequest(
                        deviceId = store.getLocalDeviceId(),
                        deviceName = store.getLocalDeviceName(),
                        credential = credential
                    )
                )

                val authResp = WireProtocol.readServerAuth(input)
                if (!authResp.accepted) {
                    socket.close()
                    _state.value = ViewerSessionUiState(
                        needsPinForHost = hostAddress,
                        errorMessage = authResp.errorMessage.ifBlank { "Connection rejected. Check pairing PIN." }
                    )
                    return@launch
                }

                store.saveTrustedDevice(
                    TrustedDevice(
                        deviceId = authResp.hostDeviceId,
                        name = authResp.hostDeviceName,
                        pairingSecret = authResp.assignedSecret,
                        lastHost = hostAddress,
                        lastPort = port
                    )
                )
                store.setLastConnectedDeviceId(authResp.hostDeviceId)

                _state.value = ViewerSessionUiState(
                    isConnecting = false,
                    isConnected = true,
                    connectedHostName = authResp.hostDeviceName
                )

                launch {
                    while (isActive && !socket.isClosed) {
                        delay(5_000)
                        sendCommand(RemoteCommand.Ping)
                    }
                }

                while (isActive && !socket.isClosed) {
                    when (val packet = WireProtocol.readServerPacket(input)) {
                        is WireProtocol.ServerPacket.ScreenInfo -> {
                            _state.value = _state.value.copy(
                                remoteWidth = packet.width.coerceAtLeast(1),
                                remoteHeight = packet.height.coerceAtLeast(1),
                                remoteTouchEnabled = packet.remoteTouchEnabled
                            )
                        }
                        is WireProtocol.ServerPacket.Frame -> {
                            val bmp = BitmapFactory.decodeByteArray(
                                packet.jpegBytes,
                                0,
                                packet.jpegBytes.size
                            )
                            if (bmp != null) {
                                _state.value = _state.value.copy(currentFrame = bmp)
                            }
                        }
                    }
                }
            }.onFailure { err ->
                if (_state.value.needsPinForHost == null) {
                    _state.value = ViewerSessionUiState(
                        errorMessage = err.message ?: "Could not reach host phone. Make sure both phones are on the same Wi-Fi or hotspot."
                    )
                }
            }
        }
    }

    fun sendTap(xNorm: Float, yNorm: Float) {
        sendCommand(RemoteCommand.Tap(xNorm, yNorm))
    }

    fun sendSwipe(
        startXNorm: Float,
        startYNorm: Float,
        endXNorm: Float,
        endYNorm: Float,
        durationMs: Long
    ) {
        sendCommand(RemoteCommand.Swipe(startXNorm, startYNorm, endXNorm, endYNorm, durationMs))
    }

    fun sendGlobalAction(action: GlobalNavAction) {
        sendCommand(RemoteCommand.GlobalAction(action))
    }

    private fun sendCommand(command: RemoteCommand) {
        val out = activeOut.get() ?: return
        scope.launch {
            runCatching {
                synchronized(out) {
                    WireProtocol.writeCommand(out, command)
                }
            }
        }
    }

    fun disconnect(clearError: Boolean = true) {
        connectionJob?.cancel()
        connectionJob = null
        activeOut.set(null)
        activeSocket.getAndSet(null)?.let { sock ->
            runCatching { sock.close() }
        }
        _state.value = if (clearError) {
            ViewerSessionUiState()
        } else {
            _state.value.copy(isConnecting = false, isConnected = false)
        }
    }
}
