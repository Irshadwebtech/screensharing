package com.activityshare.remote.protocol

import com.activityshare.remote.model.GlobalNavAction
import com.activityshare.remote.model.RemoteCommand
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class WireProtocolTest {

    @Test
    fun authHandshakeRoundTrip() {
        val bytesOut = ByteArrayOutputStream()
        val dataOut = DataOutputStream(bytesOut)

        val request = WireProtocol.ClientAuthRequest("dev-123", "Pixel 9", "482910")
        WireProtocol.writeClientAuth(dataOut, request)

        val dataIn = DataInputStream(ByteArrayInputStream(bytesOut.toByteArray()))
        val decoded = WireProtocol.readClientAuth(dataIn)

        assertEquals(request, decoded)
    }

    @Test
    fun serverFrameAndScreenInfoRoundTrip() {
        val bytesOut = ByteArrayOutputStream()
        val dataOut = DataOutputStream(bytesOut)

        val fakeJpeg = byteArrayOf(1, 2, 3, 4, 5)
        WireProtocol.writeScreenInfo(dataOut, 720, 1280, true)
        WireProtocol.writeFrame(dataOut, fakeJpeg)

        val dataIn = DataInputStream(ByteArrayInputStream(bytesOut.toByteArray()))
        val info = WireProtocol.readServerPacket(dataIn) as WireProtocol.ServerPacket.ScreenInfo
        val frame = WireProtocol.readServerPacket(dataIn) as WireProtocol.ServerPacket.Frame

        assertEquals(720, info.width)
        assertEquals(1280, info.height)
        assertTrue(info.remoteTouchEnabled)
        assertArrayEquals(fakeJpeg, frame.jpegBytes)
    }

    @Test
    fun clientCommandsRoundTrip() {
        val bytesOut = ByteArrayOutputStream()
        val dataOut = DataOutputStream(bytesOut)

        WireProtocol.writeCommand(dataOut, RemoteCommand.Tap(0.25f, 0.75f))
        WireProtocol.writeCommand(dataOut, RemoteCommand.Swipe(0.1f, 0.8f, 0.1f, 0.2f, 250L))
        WireProtocol.writeCommand(dataOut, RemoteCommand.GlobalAction(GlobalNavAction.HOME))

        val dataIn = DataInputStream(ByteArrayInputStream(bytesOut.toByteArray()))
        val tap = WireProtocol.readCommand(dataIn) as RemoteCommand.Tap
        val swipe = WireProtocol.readCommand(dataIn) as RemoteCommand.Swipe
        val nav = WireProtocol.readCommand(dataIn) as RemoteCommand.GlobalAction

        assertEquals(0.25f, tap.xNorm, 0.0001f)
        assertEquals(0.75f, tap.yNorm, 0.0001f)
        assertEquals(250L, swipe.durationMs)
        assertEquals(GlobalNavAction.HOME, nav.action)
    }
}
