package com.activityshare.remote.network

import com.activityshare.remote.model.GlobalNavAction
import com.activityshare.remote.model.RemoteCommand
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64

object FirebaseRelayTransport {

    data class RoomStatus(
        val hostId: String,
        val hostName: String,
        val online: Boolean,
        val width: Int,
        val height: Int,
        val remoteTouch: Boolean,
        val updatedAt: Long
    )

    data class AuthRequest(
        val viewerId: String,
        val viewerName: String,
        val credential: String,
        val ts: Long
    )

    data class AuthResponse(
        val accepted: Boolean,
        val hostId: String,
        val hostName: String,
        val secret: String,
        val error: String,
        val ts: Long
    )

    data class FramePayload(
        val seq: Long,
        val width: Int,
        val height: Int,
        val remoteTouch: Boolean,
        val jpegBytes: ByteArray
    )

    data class ViewerHeartbeat(
        val viewerId: String,
        val viewerName: String,
        val secret: String,
        val ts: Long
    )

    data class QueuedCommand(
        val key: String,
        val viewerId: String,
        val secret: String,
        val command: RemoteCommand
    )

    private fun roomUrl(baseUrl: String, hostId: String, path: String): String {
        val cleanBase = baseUrl.trimEnd('/')
        val cleanHost = hostId.trim()
        return "$cleanBase/activity_share/rooms/$cleanHost/$path.json"
    }

    fun putRoomStatus(baseUrl: String, status: RoomStatus): Boolean {
        val json = JSONObject().apply {
            put("hostId", status.hostId)
            put("hostName", status.hostName)
            put("online", status.online)
            put("w", status.width)
            put("h", status.height)
            put("remoteTouch", status.remoteTouch)
            put("updatedAt", status.updatedAt)
        }
        return request("PUT", roomUrl(baseUrl, status.hostId, "status"), json.toString()) != null
    }

    fun getRoomStatus(baseUrl: String, hostId: String): RoomStatus? {
        val raw = request("GET", roomUrl(baseUrl, hostId, "status"), null) ?: return null
        if (raw == "null" || raw.isBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            RoomStatus(
                hostId = obj.optString("hostId", hostId),
                hostName = obj.optString("hostName", "Remote Phone"),
                online = obj.optBoolean("online", false),
                width = obj.optInt("w", 480),
                height = obj.optInt("h", 854),
                remoteTouch = obj.optBoolean("remoteTouch", false),
                updatedAt = obj.optLong("updatedAt", 0L)
            )
        }.getOrNull()
    }

    fun clearRoomOnline(baseUrl: String, hostId: String) {
        val json = JSONObject().apply {
            put("online", false)
            put("updatedAt", System.currentTimeMillis())
        }
        patch(roomUrl(baseUrl, hostId, "status"), json.toString())
        request("DELETE", roomUrl(baseUrl, hostId, "frame"), null)
    }

    fun sendAuthRequest(baseUrl: String, hostId: String, req: AuthRequest): Boolean {
        val json = JSONObject().apply {
            put("viewerId", req.viewerId)
            put("viewerName", req.viewerName)
            put("credential", req.credential)
            put("ts", req.ts)
        }
        return request("PUT", roomUrl(baseUrl, hostId, "authReq/${req.viewerId}"), json.toString()) != null
    }

    fun pollAuthRequests(baseUrl: String, hostId: String): List<AuthRequest> {
        val raw = request("GET", roomUrl(baseUrl, hostId, "authReq"), null) ?: return emptyList()
        if (raw == "null" || raw.isBlank()) return emptyList()
        return runCatching {
            val obj = JSONObject(raw)
            buildList {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = obj.optJSONObject(key) ?: continue
                    add(
                        AuthRequest(
                            viewerId = item.optString("viewerId", key),
                            viewerName = item.optString("viewerName", "Remote Phone"),
                            credential = item.optString("credential", ""),
                            ts = item.optLong("ts", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun deleteAuthRequest(baseUrl: String, hostId: String, viewerId: String) {
        request("DELETE", roomUrl(baseUrl, hostId, "authReq/$viewerId"), null)
    }

    fun writeAuthResponse(baseUrl: String, hostId: String, viewerId: String, resp: AuthResponse): Boolean {
        val json = JSONObject().apply {
            put("accepted", resp.accepted)
            put("hostId", resp.hostId)
            put("hostName", resp.hostName)
            put("secret", resp.secret)
            put("error", resp.error)
            put("ts", resp.ts)
        }
        return request("PUT", roomUrl(baseUrl, hostId, "authResp/$viewerId"), json.toString()) != null
    }

    fun readAuthResponse(baseUrl: String, hostId: String, viewerId: String): AuthResponse? {
        val raw = request("GET", roomUrl(baseUrl, hostId, "authResp/$viewerId"), null) ?: return null
        if (raw == "null" || raw.isBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            AuthResponse(
                accepted = obj.optBoolean("accepted", false),
                hostId = obj.optString("hostId", hostId),
                hostName = obj.optString("hostName", "Remote Phone"),
                secret = obj.optString("secret", ""),
                error = obj.optString("error", ""),
                ts = obj.optLong("ts", 0L)
            )
        }.getOrNull()
    }

    fun clearAuthResponse(baseUrl: String, hostId: String, viewerId: String) {
        request("DELETE", roomUrl(baseUrl, hostId, "authResp/$viewerId"), null)
    }

    fun writeViewerHeartbeat(baseUrl: String, hostId: String, hb: ViewerHeartbeat): Boolean {
        val json = JSONObject().apply {
            put("viewerId", hb.viewerId)
            put("viewerName", hb.viewerName)
            put("secret", hb.secret)
            put("ts", hb.ts)
        }
        return request("PUT", roomUrl(baseUrl, hostId, "heartbeat"), json.toString()) != null
    }

    fun readViewerHeartbeat(baseUrl: String, hostId: String): ViewerHeartbeat? {
        val raw = request("GET", roomUrl(baseUrl, hostId, "heartbeat"), null) ?: return null
        if (raw == "null" || raw.isBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            ViewerHeartbeat(
                viewerId = obj.optString("viewerId", ""),
                viewerName = obj.optString("viewerName", "Remote Phone"),
                secret = obj.optString("secret", ""),
                ts = obj.optLong("ts", 0L)
            )
        }.getOrNull()
    }

    fun uploadFrame(
        baseUrl: String,
        hostId: String,
        seq: Long,
        width: Int,
        height: Int,
        remoteTouch: Boolean,
        jpegBytes: ByteArray
    ): Boolean {
        val encoded = Base64.getEncoder().encodeToString(jpegBytes)
        val json = JSONObject().apply {
            put("seq", seq)
            put("w", width)
            put("h", height)
            put("remoteTouch", remoteTouch)
            put("jpg", encoded)
            put("ts", System.currentTimeMillis())
        }
        return request("PUT", roomUrl(baseUrl, hostId, "frame"), json.toString()) != null
    }

    fun fetchFrame(baseUrl: String, hostId: String): FramePayload? {
        val raw = request("GET", roomUrl(baseUrl, hostId, "frame"), null) ?: return null
        if (raw == "null" || raw.isBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val jpg = obj.optString("jpg", "")
            if (jpg.isBlank()) return null
            FramePayload(
                seq = obj.optLong("seq", 0L),
                width = obj.optInt("w", 480),
                height = obj.optInt("h", 854),
                remoteTouch = obj.optBoolean("remoteTouch", false),
                jpegBytes = Base64.getDecoder().decode(jpg)
            )
        }.getOrNull()
    }

    fun pushCommand(
        baseUrl: String,
        hostId: String,
        viewerId: String,
        secret: String,
        command: RemoteCommand
    ): Boolean {
        val json = encodeCommandJson(viewerId, secret, command) ?: return false
        return request("POST", roomUrl(baseUrl, hostId, "commands"), json.toString()) != null
    }

    fun pollCommands(baseUrl: String, hostId: String): List<QueuedCommand> {
        val raw = request("GET", roomUrl(baseUrl, hostId, "commands"), null) ?: return emptyList()
        if (raw == "null" || raw.isBlank()) return emptyList()
        return runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys().asSequence().toList().sorted()
            buildList {
                for (key in keys) {
                    val item = obj.optJSONObject(key) ?: continue
                    val cmd = decodeCommandJson(item) ?: continue
                    add(
                        QueuedCommand(
                            key = key,
                            viewerId = item.optString("viewerId", ""),
                            secret = item.optString("secret", ""),
                            command = cmd
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun deleteCommands(baseUrl: String, hostId: String, keys: List<String>) {
        if (keys.isEmpty()) return
        val patchBody = JSONObject().apply {
            keys.forEach { put(it, JSONObject.NULL) }
        }
        patch(roomUrl(baseUrl, hostId, "commands"), patchBody.toString())
    }

    internal fun encodeCommandJson(viewerId: String, secret: String, command: RemoteCommand): JSONObject? {
        val json = JSONObject().apply {
            put("viewerId", viewerId)
            put("secret", secret)
            put("ts", System.currentTimeMillis())
        }
        when (command) {
            is RemoteCommand.Tap -> {
                json.put("type", "TAP")
                json.put("x1", command.xNorm.toDouble())
                json.put("y1", command.yNorm.toDouble())
            }
            is RemoteCommand.Swipe -> {
                json.put("type", "SWIPE")
                json.put("x1", command.startXNorm.toDouble())
                json.put("y1", command.startYNorm.toDouble())
                json.put("x2", command.endXNorm.toDouble())
                json.put("y2", command.endYNorm.toDouble())
                json.put("dur", command.durationMs)
            }
            is RemoteCommand.GlobalAction -> {
                json.put("type", "NAV")
                json.put("nav", command.action.code)
            }
            RemoteCommand.Ping -> return null
        }
        return json
    }

    internal fun decodeCommandJson(item: JSONObject): RemoteCommand? {
        return when (item.optString("type")) {
            "TAP" -> RemoteCommand.Tap(
                xNorm = item.optDouble("x1", 0.5).toFloat().coerceIn(0f, 1f),
                yNorm = item.optDouble("y1", 0.5).toFloat().coerceIn(0f, 1f)
            )
            "SWIPE" -> RemoteCommand.Swipe(
                startXNorm = item.optDouble("x1", 0.5).toFloat().coerceIn(0f, 1f),
                startYNorm = item.optDouble("y1", 0.5).toFloat().coerceIn(0f, 1f),
                endXNorm = item.optDouble("x2", 0.5).toFloat().coerceIn(0f, 1f),
                endYNorm = item.optDouble("y2", 0.5).toFloat().coerceIn(0f, 1f),
                durationMs = item.optLong("dur", 250L).coerceIn(40L, 2000L)
            )
            "NAV" -> {
                val action = GlobalNavAction.fromCode(item.optInt("nav", 1)) ?: GlobalNavAction.BACK
                RemoteCommand.GlobalAction(action)
            }
            else -> null
        }
    }

    private fun patch(urlString: String, body: String): String? =
        request("POST", urlString, body, methodOverride = "PATCH")

    private fun request(
        method: String,
        urlString: String,
        body: String?,
        methodOverride: String? = null
    ): String? {
        return runCatching {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 6_000
                readTimeout = 6_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                if (methodOverride != null) {
                    setRequestProperty("X-HTTP-Method-Override", methodOverride)
                }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            try {
                if (body != null) {
                    OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                        writer.write(body)
                        writer.flush()
                    }
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    return null
                }
                BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use {
                    it.readText()
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
