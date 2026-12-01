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
import com.activityshare.remote.network.NetworkUtils
import com.activityshare.remote.network.NsdDiscoveryManager
import com.activityshare.remote.protocol.WireProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

data class HostSessionUiState(
    val isSharing: Boolean = false,
    val port: Int = 0,
    val ipAddresses: List<String> = emptyList(),
    val pairingPin: String = "",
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

    private var captureWidth = 720
    private var captureHeight = 1280
    private var lastFrameSentAtMs = 0L
    private var qualityPreset = QualityPreset.BALANCED
    private var currentPin = ""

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
        // Ensure even dimensions for hardware compatibility
        if (captureWidth % 2 != 0) captureWidth -= 1
        if (captureHeight % 2 != 0) captureHeight -= 1

        val reader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val mainHandler = Handler(Looper.getMainLooper())
        reader.setOnImageAvailableListener({ imgReader ->
            val image = imgReader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val out = activeClientOut.get() ?: return@setOnImageAvailableListener
                val now = System.currentTimeMillis()
                if (now - lastFrameSentAtMs < qualityPreset.minFrameIntervalMs) {
                    return@setOnImageAvailableListener
                }
                lastFrameSentAtMs = now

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

                val jpegStream = ByteArrayOutputStream()
                frameBitmap.compress(Bitmap.CompressFormat.JPEG, qualityPreset.jpegQuality, jpegStream)
                frameBitmap.recycle()

                val bytes = jpegStream.toByteArray()
                scope.launch {
                    runCatching {
                        synchronized(out) {
                            WireProtocol.writeFrame(out, bytes)
                        }
                    }.onFailure {
                        closeActiveViewer("Viewer disconnected")
                    }
                }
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
                port = port,
                ipAddresses = ips,
                pairingPin = currentPin,
                connectedViewerName = null,
                statusMessage = "Waiting for 1-tap connection..."
            )

            while (isActive && !server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                launch {
                    handleClientConnection(client)
                }
            }
        }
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
                    lastPort = serverSocket?.localPort ?: WireProtocol.DEFAULT_PORT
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
                handleRemoteCommand(cmd, output)
            }
        }.onFailure {
            if (activeClientSocket.get() === socket) {
                closeActiveViewer("Waiting for 1-tap connection...")
            } else {
                runCatching { socket.close() }
            }
        }
    }

    private fun handleRemoteCommand(command: RemoteCommand, output: DataOutputStream) {
        val accessibility = RemoteControlAccessibilityService.instance
        when (command) {
            is RemoteCommand.Tap -> accessibility?.performTap(command.xNorm, command.yNorm)
            is RemoteCommand.Swipe -> accessibility?.performSwipe(
                command.startXNorm,
                command.startYNorm,
                command.endXNorm,
                command.endYNorm,
                command.durationMs
            )
            is RemoteCommand.GlobalAction -> accessibility?.performNavAction(command.action)
            RemoteCommand.Ping -> {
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
            }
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
