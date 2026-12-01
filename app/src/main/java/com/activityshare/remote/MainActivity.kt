package com.activityshare.remote

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.activityshare.remote.service.ScreenShareService
import com.activityshare.remote.ui.MainScreen
import com.activityshare.remote.ui.RemoteViewModel
import com.activityshare.remote.ui.ViewerCanvasScreen
import com.activityshare.remote.ui.theme.ActivityShareTheme

class MainActivity : ComponentActivity() {

    private val viewModel: RemoteViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            ActivityShareTheme {
                val dashboard by viewModel.dashboard.collectAsState()
                val hostState by viewModel.hostState.collectAsState()
                val viewerState by viewModel.viewerState.collectAsState()
                val discovered by viewModel.discoveredDevices.collectAsState()

                val screenCaptureLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    val data = result.data
                    if (result.resultCode == Activity.RESULT_OK && data != null) {
                        val intent = ScreenShareService.createStartIntent(
                            this@MainActivity,
                            result.resultCode,
                            data
                        )
                        ContextCompat.startForegroundService(this@MainActivity, intent)
                    }
                }

                val launchMediaProjectionPrompt = {
                    val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                        as MediaProjectionManager
                    screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
                }

                val notificationLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) {
                    launchMediaProjectionPrompt()
                }

                val requestShareFlow = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        launchMediaProjectionPrompt()
                    }
                }

                if (viewerState.isConnected) {
                    ViewerCanvasScreen(
                        state = viewerState,
                        onTap = viewModel::sendTap,
                        onSwipe = viewModel::sendSwipe,
                        onNavAction = viewModel::sendGlobalAction,
                        onDisconnect = viewModel::disconnectViewer
                    )
                } else {
                    MainScreen(
                        dashboard = dashboard,
                        hostState = hostState,
                        viewerState = viewerState,
                        discoveredDevices = discovered,
                        onStartHostSharing = requestShareFlow,
                        onStopHostSharing = viewModel::stopHostSharing,
                        onConnectDiscovered = viewModel::connectOneTap,
                        onConnectTrustedQuick = viewModel::connectTrustedQuick,
                        onConnectInternet = viewModel::connectInternet,
                        onConnectManual = viewModel::connectManual,
                        onRefreshDiscovery = viewModel::restartDiscovery,
                        onOpenAccessibilitySettings = viewModel::openAccessibilitySettings,
                        onSaveFirebaseUrl = viewModel::setFirebaseDatabaseUrl,
                        onToggleAutoConnectLaunch = viewModel::setAutoConnectOnLaunch,
                        onToggleAutoAcceptTrusted = viewModel::setAutoAcceptTrusted,
                        onSelectQuality = viewModel::setQualityPreset,
                        onUpdateDeviceName = viewModel::setLocalDeviceName,
                        onForgetTrustedDevice = viewModel::forgetTrustedDevice,
                        onSubmitPin = viewModel::submitPin,
                        onDismissPinPrompt = viewModel::dismissPinPrompt
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshState()
    }
}
