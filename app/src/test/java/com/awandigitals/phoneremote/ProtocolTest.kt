package com.awandigitals.phoneremote

import com.awandigitals.phoneremote.core.HostConnectionMode
import com.awandigitals.phoneremote.core.SavedHost
import com.awandigitals.phoneremote.core.protocol.AppInfo
import com.awandigitals.phoneremote.core.protocol.GestureKind
import com.awandigitals.phoneremote.core.protocol.GesturePayload
import com.awandigitals.phoneremote.core.protocol.MessageType
import com.awandigitals.phoneremote.core.protocol.NotificationPayload
import com.awandigitals.phoneremote.core.protocol.RemoteMessage
import com.awandigitals.phoneremote.core.protocol.ScreenStatus
import com.awandigitals.phoneremote.core.protocol.VideoPacket
import com.awandigitals.phoneremote.core.webrtc.DataChannelChunker
import com.awandigitals.phoneremote.core.webrtc.DataChannelReassembler
import com.awandigitals.phoneremote.core.webrtc.SignalingProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    @Test
    fun message_roundTrip_keepsTypePayloadAndTimestamp() {
        val original = RemoteMessage(
            type = MessageType.ACTION_LAUNCH_APP,
            payload = org.json.JSONObject().put("packageName", "com.whatsapp"),
            timestamp = 1_700_000_000_000L,
        )
        val decoded = RemoteMessage.decode(original.encode())!!
        assertEquals(MessageType.ACTION_LAUNCH_APP, decoded.type)
        assertEquals("com.whatsapp", decoded.payload.getString("packageName"))
        assertEquals(1_700_000_000_000L, decoded.timestamp)
    }

    @Test
    fun decode_rejectsGarbageAndMissingType() {
        assertNull(RemoteMessage.decode("bukan json"))
        assertNull(RemoteMessage.decode("""{"payload":{}}"""))
    }

    @Test
    fun decode_toleratesMissingPayload() {
        val m = RemoteMessage.decode("""{"type":"HELLO"}""")
        assertNotNull(m)
        assertEquals(0, m!!.payload.length())
    }

    @Test
    fun notificationPayload_roundTrip() {
        val p = NotificationPayload("0|com.whatsapp|1|null|10", "com.whatsapp", "WhatsApp", "Budi", "Halo!", 42L)
        assertEquals(p, NotificationPayload.fromJson(p.toJson()))
    }

    @Test
    fun appList_roundTrip_skipsEntriesWithoutPackage() {
        val apps = listOf(AppInfo("a.b", "A"), AppInfo("c.d", "C"))
        val json = AppInfo.listToJson(apps)
        json.getJSONArray("apps").put(org.json.JSONObject().put("appName", "tanpa package"))
        assertEquals(apps, AppInfo.listFromJson(json))
    }

    @Test
    fun gesturePayload_roundTrip() {
        val g = GesturePayload(GestureKind.SWIPE, 0.1f, 0.8f, 0.1f, 0.2f, 300)
        assertEquals(g, GesturePayload.fromJson(g.toJson()))
    }

    @Test
    fun screenStatus_roundTrip() {
        val status = ScreenStatus(available = true, streaming = true, width = 720, height = 1600)
        val decoded = ScreenStatus.fromJson(status.toMessage().payload)
        assertEquals(status, decoded)
    }

    @Test
    fun videoPacket_roundTrip_andFlags() {
        val payload = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1F)
        val packet = VideoPacket(
            flags = VideoPacket.FLAG_CODEC_CONFIG,
            width = 720,
            height = 1600,
            ptsUs = 123_456_789L,
            data = payload,
        )
        val decoded = VideoPacket.decode(packet.encode())
        assertNotNull(decoded)
        assertEquals(packet, decoded)
        assertTrue(decoded!!.isCodecConfig)
        assertFalse(decoded.isKeyFrame)
    }

    @Test
    fun videoPacket_rejectsInvalidBytes() {
        assertNull(VideoPacket.decode(ByteArray(5)))
        val badType = VideoPacket(VideoPacket.FLAG_KEY_FRAME, 720, 1280, 1L, byteArrayOf(1)).encode()
        badType[0] = 99
        assertNull(VideoPacket.decode(badType))
        val badSize = VideoPacket(0, 0, 1280, 1L, byteArrayOf(1)).encode()
        assertNull(VideoPacket.decode(badSize))
    }

    @Test
    fun videoPacket_encodeFromBuffer_andZeroCopyDecode_match() {
        val payload = byteArrayOf(0, 0, 0, 1, 0x65, 0x11, 0x22, 0x33, 0x44)
        val buffer = java.nio.ByteBuffer.wrap(payload)
        val encoded = VideoPacket.encodeFromBuffer(
            flags = VideoPacket.FLAG_KEY_FRAME,
            width = 480,
            height = 1072,
            ptsUs = 999_000L,
            source = buffer,
            payloadSize = payload.size,
        )
        val decoded = VideoPacket.decode(encoded)
        assertNotNull(decoded)
        assertEquals(VideoPacket.HEADER_SIZE, decoded!!.offset)
        assertEquals(payload.size, decoded.length)
        assertTrue(decoded.isKeyFrame)
        assertFalse(decoded.isCodecConfig)

        val expected = VideoPacket(
            flags = VideoPacket.FLAG_KEY_FRAME,
            width = 480,
            height = 1072,
            ptsUs = 999_000L,
            data = payload,
        )
        assertEquals(expected, decoded)
        assertEquals(expected.hashCode(), decoded.hashCode())
        assertTrue(encoded.contentEquals(decoded.encode()))
    }

    @Test
    fun savedHost_encodeDecodeList_roundTrip() {
        val list = listOf(
            SavedHost("id-1", "HP Kerja", "192.168.1.10", 8080, "123456", 1000L),
            SavedHost(
                id = "id-2",
                name = "HP Rumah (Internet)",
                address = "",
                port = 8080,
                pin = "654321",
                lastConnectedAt = 2000L,
                mode = HostConnectionMode.INTERNET,
                deviceId = "849201734",
                signalingUrl = "wss://remote.example.com/signal",
            ),
        )
        val encoded = SavedHost.encodeList(list)
        assertEquals(list, SavedHost.decodeList(encoded))
        assertEquals(emptyList<SavedHost>(), SavedHost.decodeList("bukan json"))
    }

    @Test
    fun signalingProtocol_urlNormalization_andPinHash() {
        assertEquals("wss://remote.example.com/signal", SignalingProtocol.normalizeSignalingUrl("remote.example.com"))
        assertEquals("wss://remote.example.com/signal", SignalingProtocol.normalizeSignalingUrl("https://remote.example.com"))
        assertEquals("ws://192.168.1.5:8081/signal", SignalingProtocol.normalizeSignalingUrl("http://192.168.1.5:8081"))
        assertEquals("wss://remote.example.com/custom", SignalingProtocol.normalizeSignalingUrl("wss://remote.example.com/custom"))

        val h1 = SignalingProtocol.pinHash("849 201 734", "123456")
        val h2 = SignalingProtocol.pinHash("849-201-734", "123456")
        assertEquals(64, h1.length)
        assertEquals(h1, h2)
    }

    @Test
    fun dataChannelChunker_roundTrip_singleAndMultiChunk() {
        val reassembler = DataChannelReassembler()

        val small = ByteArray(120) { (it % 251).toByte() }
        val smallChunks = DataChannelChunker.split(1, small)
        assertEquals(1, smallChunks.size)
        assertTrue(small.contentEquals(reassembler.accept(smallChunks[0])))

        val large = ByteArray(50_000) { ((it * 7) % 251).toByte() }
        val largeChunks = DataChannelChunker.split(2, large)
        assertTrue(largeChunks.size >= 4)
        var assembled: ByteArray? = null
        for (chunk in largeChunks) {
            assembled = reassembler.accept(chunk)
        }
        assertNotNull(assembled)
        assertTrue(large.contentEquals(assembled))
    }
}
