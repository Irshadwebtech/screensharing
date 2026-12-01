package com.activityshare.remote.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.activityshare.remote.MainActivity
import com.activityshare.remote.data.TrustedDeviceStore
import com.activityshare.remote.model.QualityPreset
import com.activityshare.remote.model.RemoteCommand
import com.activityshare.remote.model.TrustedDevice
import com.activityshare.remote.network.FirebaseRelayTransport
import com.activityshare.remote.network.NetworkUtils
import com.activityshare.remote.network.NsdDiscoveryManager
import com.activityshare.remote.protocol.WireProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

data class HostSessionUiState(
    val isSharing: Boolean = false,
    val hostDeviceId: String = "",
    val port: Int = 0,
    val ipAddresses: List<String> = emptyList(),
    val pairingPin: String = "",
    val internetRelayActive: Boolean = false,
    val connectedViewerName: String? = null,
    val statusMessage: String = "Ready to share"
)

class ScreenShareService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var store: TrustedDeviceStore
    private lateinit var nsdManager: NsdDiscoveryManager

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var serverSocket: ServerSocket? = null

    private val activeClientOut = AtomicReference<DataOutputStream?>(null)
    private val activeClientSocket = AtomicReference<Socket?>(null)

    private val internetViewerActive = AtomicBoolean(false)
    private val internetUploadBusy = AtomicBoolean(false)
    private val internetSeq = AtomicLong(0L)
    private val authorizedInternetSecrets = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var lastInternetFrameAtMs = 0L

    private var captureWidth = 720
    private var captureHeight = 1280
    private var lastLocalFrameAtMs = 0L
    private var qualityPreset = QualityPreset.BALANCED
    private var currentPin = ""
    private var activeFirebaseUrl = ""

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopSharingAndSelf("Screen sharing ended by system")
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = TrustedDeviceStore(applicationContext)
        nsdManager = NsdDiscoveryManager(
            context = applicationContext,
            localDeviceId = store.getLocalDeviceId(),
            isDevicePaired = { store.findTrustedDevice(it) != null }
        )
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSharingAndSelf("Sharing stopped")
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val resultData = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSharingAndSelf("Missing screen capture permission")
            return START_NOT_STICKY
        }

        qualityPreset = store.getQualityPreset()
        currentPin = store.generatePairingPin()
        activeFirebaseUrl = store.getFirebaseDatabaseUrl()

        val notification = buildNotification("Waiting for your other phone...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        startProjectionAndServer(resultCode, resultData)
        return START_NOT_STICKY
    }

    private fun startProjectionAndServer(resultCode: Int, resultData: Intent) {
        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = projectionManager.getMediaProjection(resultCode, resultData)
        if (projection == null) {
            stopSharingAndSelf("Could not start screen capture")
            return
        }
        mediaProjection = projection
        projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)

        val realW = metrics.widthPixels.coerceAtLeast(360)
        val realH = metrics.heightPixels.coerceAtLeast(640)
        val scale = qualityPreset.maxWidth.toFloat() / realW.toFloat()
        captureWidth = (realW * scale).roundToInt().coerceAtLeast(320)
        captureHeight = (realH * scale).roundToInt().coerceAtLeast(480)
        if (captureWidth % 2 != 0) captureWidth -= 1
        if (captureHeight % 2 != 0) captureHeight -= 1

        val reader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val mainHandler = Handler(Looper.getMainLooper())
        reader.setOnImageAvailableListener({ imgReader ->
            val image = imgReader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val localOut = activeClientOut.get()
                val wantInternet = internetViewerActive.get() && activeFirebaseUrl.isNotBlank()
                if (localOut == null && !wantInternet) {
                    return@setOnImageAvailableListener
                }

                val now = System.currentTimeMillis()
                val sendLocal = localOut != null && (now - lastLocalFrameAtMs >= qualityPreset.minFrameIntervalMs)
                val sendInternet = wantInternet &&
                    !internetUploadBusy.get() &&
                    (now - lastInternetFrameAtMs >= INTERNET_MIN_FRAME_MS)

                if (!sendLocal && !sendInternet) {
                    return@setOnImageAvailableListener
                }

                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * captureWidth
                val bitmapWidth = captureWidth + rowPadding / pixelStride

                val fullBitmap = Bitmap.createBitmap(
                    bitmapWidth,
                    captureHeight,
                    Bitmap.Config.ARGB_8888
                )
                fullBitmap.copyPixelsFromBuffer(buffer)

                val frameBitmap = if (rowPadding > 0) {
                    Bitmap.createBitmap(fullBitmap, 0, 0, captureWidth, captureHeight).also {
                        fullBitmap.recycle()
                    }
                } else {
                    fullBitmap
                }

                if (sendLocal && localOut != null) {
                    lastLocalFrameAtMs = now
                    val jpegStream = ByteArrayOutputStream()
                    frameBitmap.compress(Bitmap.CompressFormat.JPEG, qualityPreset.jpegQuality, jpegStream)
                    val localBytes = jpegStream.toByteArray()
                    scope.launch {
                        runCatching {
                            synchronized(localOut) {
                                WireProtocol.writeFrame(localOut, localBytes)
                            }
                        }.onFailure {
                            closeActiveViewer("Waiting for 1-tap connection...")
                        }
                    }
                }

                if (sendInternet) {
                    lastInternetFrameAtMs = now
                    internetUploadBusy.set(true)
                    val internetStream = ByteArrayOutputStream()
                    val inetQuality = qualityPreset.jpegQuality.coerceAtMost(44)
                    frameBitmap.compress(Bitmap.CompressFormat.JPEG, inetQuality, internetStream)
                    val inetBytes = internetStream.toByteArray()
                    val seq = internetSeq.incrementAndGet()
                    val hostId = store.getLocalDeviceId()
                    val fbUrl = activeFirebaseUrl
                    val w = captureWidth
                    val h = captureHeight
                    scope.launch {
                        try {
                            FirebaseRelayTransport.uploadFrame(
                                baseUrl = fbUrl,
                                hostId = hostId,
                                seq = seq,
                                width = w,
                                height = h,
                                remoteTouch = RemoteControlAccessibilityService.isEnabled(),
                                jpegBytes = inetBytes
                            )
                        } finally {
                            internetUploadBusy.set(false)
                        }
                    }
                }

                frameBitmap.recycle()
            } finally {
                image.close()
            }
        }, mainHandler)

        virtualDisplay = projection.createVirtualDisplay(
            "ActivityShareDisplay",
            captureWidth,
            captureHeight,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler
        )

        startTcpServer()
        if (activeFirebaseUrl.isNotBlank()) {
            startFirebaseRelayLoop()
        }
    }

    private fun startTcpServer() {
        scope.launch {
            val server = runCatching { ServerSocket(WireProtocol.DEFAULT_PORT) }
                .getOrElse { ServerSocket(0) }
            serverSocket = server
            val port = server.localPort
            val ips = NetworkUtils.getLocalIpv4Addresses()

            nsdManager.registerHost(store.getLocalDeviceName(), port)
            _hostState.value = HostSessionUiState(
                isSharing = true,
                hostDeviceId = store.getLocalDeviceId(),
                port = port,
                ipAddresses = ips,
                pairingPin = currentPin,
                internetRelayActive = activeFirebaseUrl.isNotBlank(),
                connectedViewerName = null,
                statusMessage = if (activeFirebaseUrl.isNotBlank()) {
                    "Live on Wi-Fi & Internet (Firebase)"
                } else {
                    "Waiting for 1-tap connection..."
                }
            )

            while (isActive && !server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                launch {
                    handleClientConnection(client)
                }
            }
        }
    }

    private fun startFirebaseRelayLoop() {
        val fbUrl = activeFirebaseUrl
        val hostId = store.getLocalDeviceId()

        // Seed authorized secrets from already paired devices if auto-accept is on
        if (store.isAutoAcceptTrusted()) {
            store.getTrustedDevices().forEach {
                authorizedInternetSecrets.add(it.pairingSecret)
            }
        }

        scope.launch {
            var lastStatusPing = 0L
            while (isActive && _hostState.value.isSharing) {
                val now = System.currentTimeMillis()
                if (now - lastStatusPing >= 4_000L) {
                    lastStatusPing = now
                    FirebaseRelayTransport.putRoomStatus(
                        baseUrl = fbUrl,
                        status = FirebaseRelayTransport.RoomStatus(
                            hostId = hostId,
                            hostName = store.getLocalDeviceName(),
                            online = true,
                            width = captureWidth,
                            height = captureHeight,
                            remoteTouch = RemoteControlAccessibilityService.isEnabled(),
                            updatedAt = now
                        )
                    )
                }

                // 1. Process incoming auth requests
                val authRequests = FirebaseRelayTransport.pollAuthRequests(fbUrl, hostId)
                for (req in authRequests) {
                    val trusted = store.findTrustedDevice(req.viewerId)
                    val isTrustedMatch = trusted != null &&
                        store.isAutoAcceptTrusted() &&
                        req.credential == trusted.pairingSecret
                    val isPinMatch = req.credential == currentPin

                    if (isTrustedMatch || isPinMatch) {
                        val secretToUse = trusted?.pairingSecret ?: store.generatePairingSecret()
                        authorizedInternetSecrets.add(secretToUse)
                        store.saveTrustedDevice(
                            TrustedDevice(
                                deviceId = req.viewerId,
                                name = req.viewerName.ifBlank { "Remote Phone" },
                                pairingSecret = secretToUse,
                                lastHost = trusted?.lastHost.orEmpty(),
                                lastPort = trusted?.lastPort ?: WireProtocol.DEFAULT_PORT,
                                supportsInternet = true
                            )
                        )
                        FirebaseRelayTransport.writeAuthResponse(
                            baseUrl = fbUrl,
                            hostId = hostId,
                            viewerId = req.viewerId,
                            resp = FirebaseRelayTransport.AuthResponse(
                                accepted = true,
                                hostId = hostId,
                                hostName = store.getLocalDeviceName(),
                                secret = secretToUse,
                                error = "",
                                ts = System.currentTimeMillis()
                            )
                        )
                    } else {
                        FirebaseRelayTransport.writeAuthResponse(
                            baseUrl = fbUrl,
                            hostId = hostId,
                            viewerId = req.viewerId,
                            resp = FirebaseRelayTransport.AuthResponse(
                                accepted = false,
                                hostId = hostId,
                                hostName = store.getLocalDeviceName(),
                                secret = "",
                                error = "Incorrect pairing PIN. Check the 6-digit PIN on the host phone.",
                                ts = System.currentTimeMillis()
                            )
                        )
                    }
                    FirebaseRelayTransport.deleteAuthRequest(fbUrl, hostId, req.viewerId)
                }

                // 2. Check active viewer heartbeat
                val hb = FirebaseRelayTransport.readViewerHeartbeat(fbUrl, hostId)
                val hbFresh = hb != null &&
                    (System.currentTimeMillis() - hb.ts) < 12_000L &&
                    isValidInternetSecret(hb.secret)

                if (hbFresh && hb != null) {
                    if (!internetViewerActive.getAndSet(true)) {
                        val name = hb.viewerName.ifBlank { "Internet Viewer" }
                        _hostState.value = _hostState.value.copy(
                            connectedViewerName = name,
                            statusMessage = "Connected over Internet to $name"
                        )
                        updateNotification("Sharing over Internet with $name")
                    }

                    // 3. Poll and execute remote commands
                    val cmds = FirebaseRelayTransport.pollCommands(fbUrl, hostId)
                    if (cmds.isNotEmpty()) {
                        val keysToDelete = mutableListOf<String>()
                        for (queued in cmds) {
                            keysToDelete.add(queued.key)
                            if (isValidInternetSecret(queued.secret)) {
                                dispatchRemoteCommand(queued.command)
                            }
                        }
                        FirebaseRelayTransport.deleteCommands(fbUrl, hostId, keysToDelete)
                        // Trigger an immediate fresh frame upload after remote touch
                        lastInternetFrameAtMs = 0L
                    }
                    delay(140L)
                } else {
                    if (internetViewerActive.getAndSet(false) && activeClientOut.get() == null) {
                        _hostState.value = _hostState.value.copy(
                            connectedViewerName = null,
                            statusMessage = "Live on Wi-Fi & Internet (Firebase)"
                        )
                        updateNotification("Waiting for your other phone...")
                    }
                    delay(750L)
                }
            }
        }
    }

    private fun isValidInternetSecret(secret: String): Boolean {
        if (secret.isBlank()) return false
        if (authorizedInternetSecrets.contains(secret)) return true
        return store.isAutoAcceptTrusted() &&
            store.getTrustedDevices().any { it.pairingSecret == secret }
    }

    private fun handleClientConnection(socket: Socket) {
        runCatching {
            socket.tcpNoDelay = true
            socket.soTimeout = 30_000
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))

            val authReq = WireProtocol.readClientAuth(input)
            val trusted = store.findTrustedDevice(authReq.deviceId)

            val isTrustedMatch = trusted != null &&
                store.isAutoAcceptTrusted() &&
                authReq.credential == trusted.pairingSecret
            val isPinMatch = authReq.credential == currentPin

            if (!isTrustedMatch && !isPinMatch) {
                WireProtocol.writeServerAuth(
                    output,
                    WireProtocol.ServerAuthResponse(
                        accepted = false,
                        hostDeviceId = store.getLocalDeviceId(),
                        hostDeviceName = store.getLocalDeviceName(),
                        assignedSecret = "",
                        errorMessage = "Incorrect pairing PIN. Check the 6-digit PIN on this phone."
                    )
                )
                socket.close()
                return
            }

            val secretToUse = trusted?.pairingSecret ?: store.generatePairingSecret()
            store.saveTrustedDevice(
                TrustedDevice(
                    deviceId = authReq.deviceId,
                    name = authReq.deviceName.ifBlank { "Paired Phone" },
                    pairingSecret = secretToUse,
                    lastHost = socket.inetAddress.hostAddress.orEmpty(),
                    lastPort = serverSocket?.localPort ?: WireProtocol.DEFAULT_PORT,
                    supportsInternet = trusted?.supportsInternet ?: (activeFirebaseUrl.isNotBlank())
                )
            )
            nsdManager.refreshPairingFlags()

            WireProtocol.writeServerAuth(
                output,
                WireProtocol.ServerAuthResponse(
                    accepted = true,
                    hostDeviceId = store.getLocalDeviceId(),
                    hostDeviceName = store.getLocalDeviceName(),
                    assignedSecret = secretToUse,
                    errorMessage = ""
                )
            )

            closeActiveViewer(null)
            activeClientSocket.set(socket)
            activeClientOut.set(output)

            synchronized(output) {
                WireProtocol.writeScreenInfo(
                    output,
                    captureWidth,
                    captureHeight,
                    RemoteControlAccessibilityService.isEnabled()
                )
            }

            val viewerName = authReq.deviceName.ifBlank { "Remote Phone" }
            _hostState.value = _hostState.value.copy(
                connectedViewerName = viewerName,
                statusMessage = "Connected to $viewerName"
            )
            updateNotification("Sharing screen with $viewerName")

            socket.soTimeout = 0
            while (!socket.isClosed) {
                val cmd = WireProtocol.readCommand(input)
                if (cmd is RemoteCommand.Ping) {
                    runCatching {
                        synchronized(output) {
                            WireProtocol.writeScreenInfo(
                                output,
                                captureWidth,
                                captureHeight,
                                RemoteControlAccessibilityService.isEnabled()
                            )
                        }
                    }
                } else {
                    dispatchRemoteCommand(cmd)
                }
            }
        }.onFailure {
            if (activeClientSocket.get() === socket) {
                closeActiveViewer("Waiting for 1-tap connection...")
            } else {
                runCatching { socket.close() }
            }
        }
    }

    private fun dispatchRemoteCommand(command: RemoteCommand) {
        val accessibility = RemoteControlAccessibilityService.instance ?: return
        when (command) {
            is RemoteCommand.Tap -> accessibility.performTap(command.xNorm, command.yNorm)
            is RemoteCommand.Swipe -> accessibility.performSwipe(
                command.startXNorm,
                command.startYNorm,
                command.endXNorm,
                command.endYNorm,
                command.durationMs
            )
            is RemoteCommand.GlobalAction -> accessibility.performNavAction(command.action)
            RemoteCommand.Ping -> Unit
        }
    }

    private fun closeActiveViewer(newMessage: String?) {
        activeClientOut.set(null)
        activeClientSocket.getAndSet(null)?.let { old ->
            runCatching { old.close() }
        }
        if (newMessage != null && _hostState.value.isSharing) {
            _hostState.value = _hostState.value.copy(
                connectedViewerName = null,
                statusMessage = newMessage
            )
            updateNotification("Waiting for your other phone...")
        }
    }

    private fun stopSharingAndSelf(reason: String) {
        cleanupResources(reason)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanupResources(reason: String) {
        val fbUrl = activeFirebaseUrl
        val hostId = if (::store.isInitialized) store.getLocalDeviceId() else ""
        if (fbUrl.isNotBlank() && hostId.isNotBlank()) {
            CoroutineScope(Dispatchers.IO).launch {
                FirebaseRelayTransport.clearRoomOnline(fbUrl, hostId)
            }
        }
        internetViewerActive.set(false)
        nsdManager.unregisterHost()
        closeActiveViewer(null)
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        }
        mediaProjection = null
        _hostState.value = HostSessionUiState(
            isSharing = false,
            hostDeviceId = hostId,
            statusMessage = reason
        )
    }

    override fun onDestroy() {
        cleanupResources("Ready to share")
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Screen Sharing Session",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows when this phone's screen is being shared"
        }
        manager.createNotificationChannel(channel)
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, ScreenShareService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("Activity Share is live")
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Sharing", stopPending)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "activity_share_live"
        private const val NOTIFICATION_ID = 1001
        private const val INTERNET_MIN_FRAME_MS = 240L
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        const val ACTION_STOP = "com.activityshare.remote.ACTION_STOP_SHARE"

        private val _hostState = MutableStateFlow(HostSessionUiState())
        val hostState: StateFlow<HostSessionUiState> = _hostState.asStateFlow()

        fun createStartIntent(context: Context, resultCode: Int, data: Intent): Intent {
            return Intent(context, ScreenShareService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
        }

        fun stop(context: Context) {
            val stopIntent = Intent(context, ScreenShareService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(stopIntent)
        }
    }
}
