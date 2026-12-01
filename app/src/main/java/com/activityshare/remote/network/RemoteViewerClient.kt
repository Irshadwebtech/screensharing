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
    val isInternetMode: Boolean = false,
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

    @Volatile
    private var internetContext: InternetSessionContext? = null

    private data class InternetSessionContext(
        val firebaseUrl: String,
        val hostId: String,
        val viewerId: String,
        val secret: String
    )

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

                val existing = store.findTrustedDevice(authResp.hostDeviceId)
                store.saveTrustedDevice(
                    TrustedDevice(
                        deviceId = authResp.hostDeviceId,
                        name = authResp.hostDeviceName,
                        pairingSecret = authResp.assignedSecret,
                        lastHost = hostAddress,
                        lastPort = port,
                        supportsInternet = existing?.supportsInternet ?: false
                    )
                )
                store.setLastConnectedDeviceId(authResp.hostDeviceId)

                _state.value = ViewerSessionUiState(
                    isConnecting = false,
                    isConnected = true,
                    isInternetMode = false,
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
                        errorMessage = err.message ?: "Could not reach host phone. Make sure both phones are on the same Wi-Fi or use Internet Mode."
                    )
                }
            }
        }
    }

    fun connectViaInternet(
        firebaseUrl: String,
        hostDeviceId: String,
        pinOverride: String? = null
    ) {
        disconnect(clearError = true)
        val cleanUrl = TrustedDeviceStore.normalizeFirebaseUrl(firebaseUrl)
        val cleanHostId = hostDeviceId.trim()
        if (cleanUrl.isBlank() || cleanHostId.isBlank()) {
            _state.value = ViewerSessionUiState(
                errorMessage = "Enter your Firebase Database URL and the other phone's Device Code."
            )
            return
        }

        val trusted = store.findTrustedDevice(cleanHostId)
        val credential = pinOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: trusted?.pairingSecret
            ?: ""

        if (credential.isEmpty()) {
            _state.value = ViewerSessionUiState(
                errorMessage = "Enter the 6-digit pairing PIN shown on your faraway phone (only needed once)."
            )
            return
        }

        _state.value = ViewerSessionUiState(isConnecting = true, isInternetMode = true)

        connectionJob = scope.launch {
            val status = FirebaseRelayTransport.getRoomStatus(cleanUrl, cleanHostId)
            if (status == null) {
                _state.value = ViewerSessionUiState(
                    errorMessage = "Phone '$cleanHostId' not found in Firebase. Check the Device Code, Firebase URL, and make sure Firebase Database Rules allow read/write."
                )
                return@launch
            }
            if (!status.online || (System.currentTimeMillis() - status.updatedAt) > 30_000L) {
                _state.value = ViewerSessionUiState(
                    errorMessage = "${status.hostName} is offline right now. Tap 'Share This Phone' on that phone first."
                )
                return@launch
            }

            val viewerId = store.getLocalDeviceId()
            FirebaseRelayTransport.clearAuthResponse(cleanUrl, cleanHostId, viewerId)
            val sent = FirebaseRelayTransport.sendAuthRequest(
                baseUrl = cleanUrl,
                hostId = cleanHostId,
                req = FirebaseRelayTransport.AuthRequest(
                    viewerId = viewerId,
                    viewerName = store.getLocalDeviceName(),
                    credential = credential,
                    ts = System.currentTimeMillis()
                )
            )
            if (!sent) {
                _state.value = ViewerSessionUiState(
                    errorMessage = "Failed to send connection request to Firebase. Check internet & database rules."
                )
                return@launch
            }

            var authResp: FirebaseRelayTransport.AuthResponse? = null
            repeat(24) {
                if (!isActive) return@launch
                delay(350L)
                val resp = FirebaseRelayTransport.readAuthResponse(cleanUrl, cleanHostId, viewerId)
                if (resp != null) {
                    authResp = resp
                    return@repeat
                }
            }

            val finalResp = authResp
            if (finalResp == null) {
                _state.value = ViewerSessionUiState(
                    errorMessage = "Host phone did not respond in time. Check its internet connection."
                )
                return@launch
            }
            if (!finalResp.accepted) {
                _state.value = ViewerSessionUiState(
                    errorMessage = finalResp.error.ifBlank { "Pairing PIN rejected." }
                )
                return@launch
            }

            val existing = store.findTrustedDevice(cleanHostId)
            store.saveTrustedDevice(
                TrustedDevice(
                    deviceId = cleanHostId,
                    name = finalResp.hostName,
                    pairingSecret = finalResp.secret,
                    lastHost = existing?.lastHost.orEmpty(),
                    lastPort = existing?.lastPort ?: WireProtocol.DEFAULT_PORT,
                    supportsInternet = true
                )
            )
            store.setLastConnectedDeviceId(cleanHostId)

            val session = InternetSessionContext(
                firebaseUrl = cleanUrl,
                hostId = cleanHostId,
                viewerId = viewerId,
                secret = finalResp.secret
            )
            internetContext = session

            _state.value = ViewerSessionUiState(
                isConnecting = false,
                isConnected = true,
                isInternetMode = true,
                connectedHostName = finalResp.hostName,
                remoteWidth = status.width.coerceAtLeast(1),
                remoteHeight = status.height.coerceAtLeast(1),
                remoteTouchEnabled = status.remoteTouch
            )

            // Heartbeat loop tells host to stream frames
            launch {
                while (isActive && internetContext === session) {
                    FirebaseRelayTransport.writeViewerHeartbeat(
                        baseUrl = cleanUrl,
                        hostId = cleanHostId,
                        hb = FirebaseRelayTransport.ViewerHeartbeat(
                            viewerId = viewerId,
                            viewerName = store.getLocalDeviceName(),
                            secret = session.secret,
                            ts = System.currentTimeMillis()
                        )
                    )
                    delay(3_000L)
                }
            }

            // Frame polling loop
            var lastSeq = -1L
            while (isActive && internetContext === session) {
                val frame = FirebaseRelayTransport.fetchFrame(cleanUrl, cleanHostId)
                if (frame != null && frame.seq != lastSeq) {
                    lastSeq = frame.seq
                    val bmp = BitmapFactory.decodeByteArray(
                        frame.jpegBytes,
                        0,
                        frame.jpegBytes.size
                    )
                    _state.value = _state.value.copy(
                        remoteWidth = frame.width.coerceAtLeast(1),
                        remoteHeight = frame.height.coerceAtLeast(1),
                        remoteTouchEnabled = frame.remoteTouch,
                        currentFrame = bmp ?: _state.value.currentFrame
                    )
                }
                delay(180L)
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
        val inet = internetContext
        if (inet != null) {
            if (command is RemoteCommand.Ping) return
            scope.launch {
                FirebaseRelayTransport.pushCommand(
                    baseUrl = inet.firebaseUrl,
                    hostId = inet.hostId,
                    viewerId = inet.viewerId,
                    secret = inet.secret,
                    command = command
                )
            }
            return
        }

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
        internetContext = null
        connectionJob?.cancel()
        connectionJob = null
        activeOut.set(null)
        activeSocket.getAndSet(null)?.let { sock ->
            runCatching { sock.close() }
        }
        _state.value = if (clearError) {
            ViewerSessionUiState()
        } else {
            _state.value.copy(isConnecting = false, isConnected = false, isInternetMode = false)
        }
    }
}
