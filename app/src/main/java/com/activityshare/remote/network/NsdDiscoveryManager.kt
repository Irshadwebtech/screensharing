package com.activityshare.remote.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.activityshare.remote.model.DiscoveredDevice
import com.activityshare.remote.protocol.WireProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.charset.StandardCharsets
import kotlin.coroutines.resume

class NsdDiscoveryManager(
    context: Context,
    private val localDeviceId: String,
    private val isDevicePaired: (String) -> Boolean
) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val resolveMutex = Mutex()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<DiscoveredDevice>> = _discoveredDevices.asStateFlow()

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun registerHost(deviceName: String, port: Int) {
        unregisterHost()
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "AS_${deviceName.take(18)}_${localDeviceId.take(4)}"
            serviceType = WireProtocol.SERVICE_TYPE
            setPort(port)
            setAttribute("id", localDeviceId)
            setAttribute("name", deviceName)
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun unregisterHost() {
        registrationListener?.let { listener ->
            runCatching { nsdManager.unregisterService(listener) }
        }
        registrationListener = null
    }

    fun startDiscovery() {
        stopDiscovery()
        acquireMulticastLock()

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType != WireProtocol.SERVICE_TYPE &&
                    !serviceInfo.serviceType.contains("_activityshare._tcp")
                ) {
                    return
                }
                scope.launch {
                    resolveServiceSequentially(serviceInfo)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val lostName = serviceInfo.serviceName
                _discoveredDevices.value = _discoveredDevices.value.filterNot {
                    lostName.contains(it.deviceId.take(4)) && lostName.contains(it.name.take(8))
                }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }

        discoveryListener = listener
        runCatching {
            nsdManager.discoverServices(WireProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stopDiscovery() {
        discoveryListener?.let { listener ->
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
        releaseMulticastLock()
    }

    fun refreshPairingFlags() {
        _discoveredDevices.value = _discoveredDevices.value.map { device ->
            device.copy(isPaired = isDevicePaired(device.deviceId))
        }.sortedByDescending { it.isPaired }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveServiceSequentially(serviceInfo: NsdServiceInfo) {
        resolveMutex.withLock {
            val resolved = kotlinx.coroutines.suspendCancellableCoroutine<NsdServiceInfo?> { cont ->
                val resolveListener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        if (cont.isActive) cont.resume(info)
                    }
                }
                runCatching {
                    nsdManager.resolveService(serviceInfo, resolveListener)
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            } ?: return

            val attrs = resolved.attributes
            val remoteId = attrs["id"]?.toString(StandardCharsets.UTF_8) ?: resolved.serviceName
            if (remoteId == localDeviceId) return

            val remoteName = attrs["name"]?.toString(StandardCharsets.UTF_8)
                ?: resolved.serviceName.removePrefix("AS_")
            val host = resolved.host?.hostAddress ?: return
            val port = resolved.port
            if (port <= 0) return

            val entry = DiscoveredDevice(
                deviceId = remoteId,
                name = remoteName,
                hostAddress = host,
                port = port,
                isPaired = isDevicePaired(remoteId)
            )
            val current = _discoveredDevices.value.filterNot { it.deviceId == remoteId }.toMutableList()
            current.add(entry)
            _discoveredDevices.value = current.sortedByDescending { it.isPaired }
        }
    }

    private fun acquireMulticastLock() {
        runCatching {
            if (multicastLock == null) {
                multicastLock = wifiManager?.createMulticastLock("ActivityShareNsd")?.apply {
                    setReferenceCounted(true)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
    }
}
