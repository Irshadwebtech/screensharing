package com.activityshare.remote.protocol

import com.activityshare.remote.model.GlobalNavAction
import com.activityshare.remote.model.RemoteCommand
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException

object WireProtocol {
    const val DEFAULT_PORT = 48720
    const val SERVICE_TYPE = "_activityshare._tcp."

    private const val PACKET_FRAME: Byte = 0x01
    private const val PACKET_INFO: Byte = 0x02

    private const val PACKET_TAP: Byte = 0x10
    private const val PACKET_SWIPE: Byte = 0x11
    private const val PACKET_GLOBAL: Byte = 0x12
    private const val PACKET_PING: Byte = 0x13

    private const val MAX_FRAME_BYTES = 6 * 1024 * 1024

    sealed interface ServerPacket {
        data class Frame(val jpegBytes: ByteArray) : ServerPacket
        data class ScreenInfo(
            val width: Int,
            val height: Int,
            val remoteTouchEnabled: Boolean
        ) : ServerPacket
    }

    data class ClientAuthRequest(
        val deviceId: String,
        val deviceName: String,
        val credential: String
    )

    data class ServerAuthResponse(
        val accepted: Boolean,
        val hostDeviceId: String,
        val hostDeviceName: String,
        val assignedSecret: String,
        val errorMessage: String
    )

    fun writeClientAuth(out: DataOutputStream, request: ClientAuthRequest) {
        out.writeUTF(request.deviceId)
        out.writeUTF(request.deviceName)
        out.writeUTF(request.credential)
        out.flush()
    }

    fun readClientAuth(input: DataInputStream): ClientAuthRequest {
        val deviceId = input.readUTF()
        val deviceName = input.readUTF()
        val credential = input.readUTF()
        return ClientAuthRequest(deviceId, deviceName, credential)
    }

    fun writeServerAuth(out: DataOutputStream, response: ServerAuthResponse) {
        out.writeBoolean(response.accepted)
        out.writeUTF(response.hostDeviceId)
        out.writeUTF(response.hostDeviceName)
        out.writeUTF(response.assignedSecret)
        out.writeUTF(response.errorMessage)
        out.flush()
    }

    fun readServerAuth(input: DataInputStream): ServerAuthResponse {
        val accepted = input.readBoolean()
        val hostId = input.readUTF()
        val hostName = input.readUTF()
        val secret = input.readUTF()
        val err = input.readUTF()
        return ServerAuthResponse(accepted, hostId, hostName, secret, err)
    }

    fun writeFrame(out: DataOutputStream, jpegBytes: ByteArray) {
        out.writeByte(PACKET_FRAME.toInt())
        out.writeInt(jpegBytes.size)
        out.write(jpegBytes)
        out.flush()
    }

    fun writeScreenInfo(
        out: DataOutputStream,
        width: Int,
        height: Int,
        remoteTouchEnabled: Boolean
    ) {
        out.writeByte(PACKET_INFO.toInt())
        out.writeInt(width)
        out.writeInt(height)
        out.writeBoolean(remoteTouchEnabled)
        out.flush()
    }

    fun readServerPacket(input: DataInputStream): ServerPacket {
        val type = input.readByte()
        return when (type) {
            PACKET_FRAME -> {
                val len = input.readInt()
                if (len <= 0 || len > MAX_FRAME_BYTES) {
                    throw EOFException("Invalid frame size: $len")
                }
                val bytes = ByteArray(len)
                input.readFully(bytes)
                ServerPacket.Frame(bytes)
            }
            PACKET_INFO -> {
                val width = input.readInt()
                val height = input.readInt()
                val touchEnabled = input.readBoolean()
                ServerPacket.ScreenInfo(width, height, touchEnabled)
            }
            else -> throw EOFException("Unknown server packet type: $type")
        }
    }

    fun writeCommand(out: DataOutputStream, command: RemoteCommand) {
        when (command) {
            is RemoteCommand.Tap -> {
                out.writeByte(PACKET_TAP.toInt())
                out.writeFloat(command.xNorm.coerceIn(0f, 1f))
                out.writeFloat(command.yNorm.coerceIn(0f, 1f))
            }
            is RemoteCommand.Swipe -> {
                out.writeByte(PACKET_SWIPE.toInt())
                out.writeFloat(command.startXNorm.coerceIn(0f, 1f))
                out.writeFloat(command.startYNorm.coerceIn(0f, 1f))
                out.writeFloat(command.endXNorm.coerceIn(0f, 1f))
                out.writeFloat(command.endYNorm.coerceIn(0f, 1f))
                out.writeLong(command.durationMs.coerceIn(40L, 2000L))
            }
            is RemoteCommand.GlobalAction -> {
                out.writeByte(PACKET_GLOBAL.toInt())
                out.writeInt(command.action.code)
            }
            RemoteCommand.Ping -> {
                out.writeByte(PACKET_PING.toInt())
            }
        }
        out.flush()
    }

    fun readCommand(input: DataInputStream): RemoteCommand {
        val type = input.readByte()
        return when (type) {
            PACKET_TAP -> RemoteCommand.Tap(
                xNorm = input.readFloat().coerceIn(0f, 1f),
                yNorm = input.readFloat().coerceIn(0f, 1f)
            )
            PACKET_SWIPE -> RemoteCommand.Swipe(
                startXNorm = input.readFloat().coerceIn(0f, 1f),
                startYNorm = input.readFloat().coerceIn(0f, 1f),
                endXNorm = input.readFloat().coerceIn(0f, 1f),
                endYNorm = input.readFloat().coerceIn(0f, 1f),
                durationMs = input.readLong().coerceIn(40L, 2000L)
            )
            PACKET_GLOBAL -> {
                val action = GlobalNavAction.fromCode(input.readInt()) ?: GlobalNavAction.BACK
                RemoteCommand.GlobalAction(action)
            }
            PACKET_PING -> RemoteCommand.Ping
            else -> throw EOFException("Unknown client packet type: $type")
        }
    }
}
