package com.activityshare.remote.data

import android.content.Context
import android.os.Build
import com.activityshare.remote.model.QualityPreset
import com.activityshare.remote.model.TrustedDevice
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID

class TrustedDeviceStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val random = SecureRandom()

    fun getLocalDeviceId(): String {
        val existing = prefs.getString(KEY_LOCAL_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString().take(12)
        prefs.edit().putString(KEY_LOCAL_DEVICE_ID, created).apply()
        return created
    }

    fun getLocalDeviceName(): String {
        val saved = prefs.getString(KEY_LOCAL_DEVICE_NAME, null)
        if (!saved.isNullOrBlank()) return saved
        val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Phone"
        return model.take(28)
    }

    fun setLocalDeviceName(name: String) {
        val clean = name.trim().take(28)
        if (clean.isNotEmpty()) {
            prefs.edit().putString(KEY_LOCAL_DEVICE_NAME, clean).apply()
        }
    }

    fun isAutoConnectOnLaunch(): Boolean =
        prefs.getBoolean(KEY_AUTO_CONNECT_LAUNCH, false)

    fun setAutoConnectOnLaunch(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CONNECT_LAUNCH, enabled).apply()
    }

    fun isAutoAcceptTrusted(): Boolean =
        prefs.getBoolean(KEY_AUTO_ACCEPT_TRUSTED, true)

    fun setAutoAcceptTrusted(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_ACCEPT_TRUSTED, enabled).apply()
    }

    fun getQualityPreset(): QualityPreset {
        val name = prefs.getString(KEY_QUALITY_PRESET, QualityPreset.BALANCED.name)
        return QualityPreset.entries.firstOrNull { it.name == name } ?: QualityPreset.BALANCED
    }

    fun setQualityPreset(preset: QualityPreset) {
        prefs.edit().putString(KEY_QUALITY_PRESET, preset.name).apply()
    }

    fun getLastConnectedDeviceId(): String? =
        prefs.getString(KEY_LAST_CONNECTED_ID, null)

    fun setLastConnectedDeviceId(deviceId: String?) {
        prefs.edit().putString(KEY_LAST_CONNECTED_ID, deviceId).apply()
    }

    fun getFirebaseDatabaseUrl(): String =
        prefs.getString(KEY_FIREBASE_URL, "").orEmpty()

    fun setFirebaseDatabaseUrl(url: String) {
        val normalized = normalizeFirebaseUrl(url)
        prefs.edit().putString(KEY_FIREBASE_URL, normalized).apply()
    }

    fun getTrustedDevices(): List<TrustedDevice> {
        val raw = prefs.getString(KEY_TRUSTED_DEVICES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        TrustedDevice(
                            deviceId = obj.getString("deviceId"),
                            name = obj.getString("name"),
                            pairingSecret = obj.getString("pairingSecret"),
                            lastHost = obj.optString("lastHost", ""),
                            lastPort = obj.optInt("lastPort", 48720),
                            supportsInternet = obj.optBoolean("supportsInternet", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun findTrustedDevice(deviceId: String): TrustedDevice? =
        getTrustedDevices().firstOrNull { it.deviceId == deviceId }

    fun saveTrustedDevice(device: TrustedDevice) {
        val updated = getTrustedDevices()
            .filterNot { it.deviceId == device.deviceId }
            .toMutableList()
        updated.add(0, device)
        writeTrustedDevices(updated)
    }

    fun removeTrustedDevice(deviceId: String) {
        val updated = getTrustedDevices().filterNot { it.deviceId == deviceId }
        writeTrustedDevices(updated)
        if (getLastConnectedDeviceId() == deviceId) {
            setLastConnectedDeviceId(updated.firstOrNull()?.deviceId)
        }
    }

    fun generatePairingPin(): String {
        val num = random.nextInt(900000) + 100000
        return num.toString()
    }

    fun generatePairingSecret(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun writeTrustedDevices(devices: List<TrustedDevice>) {
        val array = JSONArray()
        devices.forEach { device ->
            array.put(
                JSONObject().apply {
                    put("deviceId", device.deviceId)
                    put("name", device.name)
                    put("pairingSecret", device.pairingSecret)
                    put("lastHost", device.lastHost)
                    put("lastPort", device.lastPort)
                    put("supportsInternet", device.supportsInternet)
                }
            )
        }
        prefs.edit().putString(KEY_TRUSTED_DEVICES, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "activity_share_prefs"
        private const val KEY_LOCAL_DEVICE_ID = "local_device_id"
        private const val KEY_LOCAL_DEVICE_NAME = "local_device_name"
        private const val KEY_AUTO_CONNECT_LAUNCH = "auto_connect_launch"
        private const val KEY_AUTO_ACCEPT_TRUSTED = "auto_accept_trusted"
        private const val KEY_QUALITY_PRESET = "quality_preset"
        private const val KEY_LAST_CONNECTED_ID = "last_connected_id"
        private const val KEY_FIREBASE_URL = "firebase_database_url"
        private const val KEY_TRUSTED_DEVICES = "trusted_devices"

        fun normalizeFirebaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                "https://$trimmed"
            }
            return withScheme.trimEnd('/')
        }
    }
}
