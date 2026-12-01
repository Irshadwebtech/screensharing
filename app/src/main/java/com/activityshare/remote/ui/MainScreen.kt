package com.activityshare.remote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.activityshare.remote.model.DiscoveredDevice
import com.activityshare.remote.model.QualityPreset
import com.activityshare.remote.model.TrustedDevice
import com.activityshare.remote.network.ViewerSessionUiState
import com.activityshare.remote.protocol.WireProtocol
import com.activityshare.remote.service.HostSessionUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
    dashboard: MainDashboardState,
    hostState: HostSessionUiState,
    viewerState: ViewerSessionUiState,
    discoveredDevices: List<DiscoveredDevice>,
    onStartHostSharing: () -> Unit,
    onStopHostSharing: () -> Unit,
    onConnectDiscovered: (DiscoveredDevice) -> Unit,
    onConnectTrustedQuick: (TrustedDevice) -> Unit,
    onConnectInternet: (String, String?) -> Unit,
    onConnectManual: (String, String, String) -> Unit,
    onRefreshDiscovery: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onSaveFirebaseUrl: (String) -> Unit,
    onToggleAutoConnectLaunch: (Boolean) -> Unit,
    onToggleAutoAcceptTrusted: (Boolean) -> Unit,
    onSelectQuality: (QualityPreset) -> Unit,
    onUpdateDeviceName: (String) -> Unit,
    onForgetTrustedDevice: (String) -> Unit,
    onSubmitPin: (String) -> Unit,
    onDismissPinPrompt: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var showRenameDialog by remember { mutableStateOf(false) }
    var showManualConnect by remember { mutableStateOf(false) }
    var showInternetPairForm by remember { mutableStateOf(false) }

    var firebaseUrlInput by remember(dashboard.firebaseDatabaseUrl) {
        mutableStateOf(dashboard.firebaseDatabaseUrl)
    }
    var remoteCodeInput by remember { mutableStateOf("") }
    var remotePinInput by remember { mutableStateOf("") }

    var manualIp by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf(WireProtocol.DEFAULT_PORT.toString()) }
    var manualPin by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Activity Share",
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${dashboard.localDeviceName} · Code: ${dashboard.localDeviceId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showRenameDialog = true }) {
                        Icon(Icons.Default.Edit, contentDescription = "Rename device")
                    }
                    IconButton(onClick = onRefreshDiscovery) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh nearby phones")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!viewerState.errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = viewerState.errorMessage,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            if (viewerState.isConnecting) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            text = if (viewerState.isInternetMode) {
                                "Connecting to faraway phone via Firebase..."
                            } else {
                                "Connecting with one-tap..."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // 1. REMOTE INTERNET ACCESS (4G / DIFFERENT WI-FI) CARD
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Faraway Phone (Any Wi-Fi / 4G / 5G)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Control your other phone from anywhere via Firebase",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Show this phone's Device Code with copy button
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = "This Phone's Device Code",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = dashboard.localDeviceId,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(dashboard.localDeviceId))
                                }
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy Device Code")
                            }
                        }
                    }

                    // Firebase RTDB URL setup (saved once)
                    OutlinedTextField(
                        value = firebaseUrlInput,
                        onValueChange = { firebaseUrlInput = it },
                        label = { Text("Firebase Realtime Database URL") },
                        placeholder = { Text("https://your-project-default-rtdb.firebaseio.com") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (firebaseUrlInput.trim() != dashboard.firebaseDatabaseUrl) {
                        Button(
                            onClick = { onSaveFirebaseUrl(firebaseUrlInput) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Save Firebase URL")
                        }
                    } else if (dashboard.firebaseDatabaseUrl.isBlank()) {
                        Text(
                            text = "Paste your Firebase Realtime Database URL on both phones once to enable internet remote access.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Paired internet phones -> 1-Tap Connect!
                    val internetPaired = dashboard.trustedDevices.filter { it.supportsInternet }
                    if (dashboard.firebaseDatabaseUrl.isNotBlank() && internetPaired.isNotEmpty()) {
                        internetPaired.forEach { trusted ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = trusted.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Code: ${trusted.deviceId} · Paired for Internet",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Button(
                                        onClick = { onConnectInternet(trusted.deviceId, null) }
                                    ) {
                                        Text("1-Tap Connect")
                                    }
                                }
                            }
                        }
                    }

                    if (dashboard.firebaseDatabaseUrl.isNotBlank()) {
                        TextButton(
                            onClick = { showInternetPairForm = !showInternetPairForm },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Pair a Faraway Phone")
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = if (showInternetPairForm) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null
                            )
                        }

                        AnimatedVisibility(visible = showInternetPairForm) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = remoteCodeInput,
                                    onValueChange = { remoteCodeInput = it },
                                    label = { Text("Other Phone's Device Code") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = remotePinInput,
                                    onValueChange = { if (it.length <= 6) remotePinInput = it },
                                    label = { Text("6-Digit PIN (shown on other phone)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        onConnectInternet(remoteCodeInput.trim(), remotePinInput.trim())
                                    },
                                    enabled = remoteCodeInput.isNotBlank() && remotePinInput.length >= 4,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Pair & Connect Over Internet")
                                }
                            }
                        }
                    }
                }
            }

            // 2. LOCAL WI-FI / HOTSPOT ONE-TAP ACCESS CARD
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Nearby Wi-Fi / Hotspot (Fastest)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Auto-discovers phones on the same Wi-Fi or hotspot",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (discoveredDevices.isEmpty()) {
                        Text(
                            text = "No nearby phones detected on local Wi-Fi yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        discoveredDevices.forEach { device ->
                            DiscoveredDeviceRow(
                                device = device,
                                onConnect = { onConnectDiscovered(device) }
                            )
                        }
                    }

                    val offlineLocal = dashboard.trustedDevices.filter { trusted ->
                        discoveredDevices.none { it.deviceId == trusted.deviceId } && trusted.lastHost.isNotBlank()
                    }
                    if (offlineLocal.isNotEmpty()) {
                        offlineLocal.forEach { trusted ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.PhoneAndroid, contentDescription = null)
                                        Column {
                                            Text(trusted.name, fontWeight = FontWeight.Medium)
                                            Text(
                                                "${trusted.lastHost}:${trusted.lastPort}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    FilledTonalButton(onClick = { onConnectTrustedQuick(trusted) }) {
                                        Text("Connect")
                                    }
                                }
                            }
                        }
                    }

                    TextButton(
                        onClick = { showManualConnect = !showManualConnect },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Manual IP & PIN")
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = if (showManualConnect) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null
                        )
                    }

                    AnimatedVisibility(visible = showManualConnect) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = manualIp,
                                onValueChange = { manualIp = it },
                                label = { Text("Host IP (e.g. 192.168.1.42)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = manualPort,
                                    onValueChange = { manualPort = it },
                                    label = { Text("Port") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = manualPin,
                                    onValueChange = { manualPin = it },
                                    label = { Text("6-Digit PIN") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1.4f)
                                )
                            }
                            Button(
                                onClick = { onConnectManual(manualIp, manualPort, manualPin) },
                                enabled = manualIp.isNotBlank() && manualPin.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Connect Manually")
                            }
                        }
                    }
                }
            }

            // 3. SHARE THIS PHONE (HOST) CARD
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ScreenShare,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Column {
                            Text(
                                text = "Share This Phone's Screen",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = hostState.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (hostState.isSharing) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Pairing PIN: ${hostState.pairingPin}",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "Device Code: ${dashboard.localDeviceId}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                val ipLabel = hostState.ipAddresses.firstOrNull() ?: "Local Wi-Fi"
                                Text(
                                    text = "Wi-Fi: $ipLabel:${hostState.port}" +
                                        if (hostState.internetRelayActive) " · Internet Ready" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }

                        Button(
                            onClick = onStopHostSharing,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.StopScreenShare, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Stop Sharing")
                        }
                    } else {
                        Button(
                            onClick = onStartHostSharing,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.ScreenShare, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Share This Phone")
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (dashboard.accessibilityEnabled) {
                                        Icons.Default.CheckCircle
                                    } else {
                                        Icons.Default.TouchApp
                                    },
                                    contentDescription = null,
                                    tint = if (dashboard.accessibilityEnabled) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Column {
                                    Text(
                                        text = if (dashboard.accessibilityEnabled) {
                                            "Remote Touch Enabled"
                                        } else {
                                            "Enable Remote Touch"
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = if (dashboard.accessibilityEnabled) {
                                            "Your paired phone can tap & swipe"
                                        } else {
                                            "Optional: allow taps & swipes from your other phone"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (!dashboard.accessibilityEnabled) {
                                OutlinedButton(onClick = onOpenAccessibilitySettings) {
                                    Text("Enable")
                                }
                            }
                        }
                    }
                }
            }

            // 4. ZERO-CLICK AUTOMATION & QUALITY CARD
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Zero-Click & Stream Settings",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Zero-Click Auto-Connect",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Automatically open your paired phone's screen on app launch",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = dashboard.autoConnectOnLaunch,
                            onCheckedChange = onToggleAutoConnectLaunch
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "1-Tap Reconnect (Skip PIN)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Auto-accept previously paired phones without re-entering PIN",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = dashboard.autoAcceptTrusted,
                            onCheckedChange = onToggleAutoAcceptTrusted
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Stream Quality",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            QualityPreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = dashboard.qualityPreset == preset,
                                    onClick = { onSelectQuality(preset) },
                                    label = { Text(preset.label) }
                                )
                            }
                        }
                        Text(
                            text = dashboard.qualityPreset.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (dashboard.trustedDevices.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Default.Devices,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Paired Phones",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            dashboard.trustedDevices.forEach { device ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${device.name} (${device.deviceId})",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    IconButton(onClick = { onForgetTrustedDevice(device.deviceId) }) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "Forget ${device.name}"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (showRenameDialog) {
        var nameInput by remember(dashboard.localDeviceName) {
            mutableStateOf(dashboard.localDeviceName)
        }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Device Name") },
            text = {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("Name shown to your other phone") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onUpdateDeviceName(nameInput)
                    showRenameDialog = false
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    dashboard.pendingPinPrompt?.let { prompt ->
        var pinInput by remember(prompt) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onDismissPinPrompt,
            title = { Text("Pair with ${prompt.deviceName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter the 6-digit PIN shown on ${prompt.deviceName}. Next time, it will connect with 1 tap.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { if (it.length <= 6) pinInput = it },
                        label = { Text("6-Digit PIN") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { onSubmitPin(pinInput) },
                    enabled = pinInput.length >= 4
                ) {
                    Text("Pair & Connect")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissPinPrompt) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun DiscoveredDeviceRow(
    device: DiscoveredDevice,
    onConnect: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (device.isPaired) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Default.PhoneAndroid,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column {
                    Text(
                        text = device.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (device.isPaired) {
                            "Paired · Ready for 1-tap connect"
                        } else {
                            "${device.hostAddress}:${device.port}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Button(onClick = onConnect) {
                Text(if (device.isPaired) "1-Tap Connect" else "Pair")
            }
        }
    }
}
