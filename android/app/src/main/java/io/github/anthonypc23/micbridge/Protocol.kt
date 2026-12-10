package io.github.anthonypc23.micbridge

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Protocolo mic-bridge v1 — veja protocol/PROTOCOL.md na raiz do repositório. */
object Protocol {
    const val VERSION = 1
    const val HEADER_LEN = 12
    const val AUDIO_PORT = 50505
    const val DISCOVERY_PORT = 50506

    const val SAMPLE_RATE = 48_000
    const val FRAMES_PER_PACKET = 480 // 10 ms
    const val FORMAT_PCM_S16LE = 0

    const val AUDIO = 0
    const val PING = 1
    const val PONG = 2
    const val HELLO = 3
    const val HELLO_ACK = 4
    const val BYE = 5
    const val DISCOVER = 6
    const val DISCOVER_REPLY = 7

    const val RESULT_OK = 0
    const val RESULT_INCOMPATIBLE_VERSION = 1
    const val RESULT_UNSUPPORTED_FORMAT = 2

    class Packet(
        val version: Int,
        val type: Int,
        val seq: Int,
        val timestamp: Int,
        val payload: ByteBuffer, // little-endian, posicionado no início do payload
    )

    fun encode(type: Int, seq: Int = 0, timestamp: Int = 0, payload: ByteArray? = null, payloadLen: Int = payload?.size ?: 0): ByteArray {
        val out = ByteArray(HEADER_LEN + payloadLen)
        val b = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        b.put('M'.code.toByte()).put('B'.code.toByte())
        b.put(VERSION.toByte()).put(type.toByte())
        b.putInt(seq).putInt(timestamp)
        if (payload != null && payloadLen > 0) b.put(payload, 0, payloadLen)
        return out
    }

    fun parse(buf: ByteArray, len: Int): Packet? {
        if (len < HEADER_LEN || buf[0] != 'M'.code.toByte() || buf[1] != 'B'.code.toByte()) return null
        val b = ByteBuffer.wrap(buf, 0, len).order(ByteOrder.LITTLE_ENDIAN)
        b.position(2)
        val version = b.get().toInt() and 0xFF
        val type = b.get().toInt() and 0xFF
        val seq = b.int
        val ts = b.int
        return Packet(version, type, seq, ts, b.slice().order(ByteOrder.LITTLE_ENDIAN))
    }

    fun hello(deviceName: String): ByteArray {
        val name = shortStr(deviceName)
        val p = ByteBuffer.allocate(6 + name.size).order(ByteOrder.LITTLE_ENDIAN)
        p.putInt(SAMPLE_RATE).put(1).put(FORMAT_PCM_S16LE.toByte()).put(name)
        return encode(HELLO, payload = p.array())
    }

    /** u8 tamanho + bytes UTF-8 (máx. 255 bytes). */
    fun shortStr(s: String): ByteArray {
        var bytes = s.toByteArray(Charsets.UTF_8)
        if (bytes.size > 255) bytes = s.take(80).toByteArray(Charsets.UTF_8).copyOf(255)
        return byteArrayOf(bytes.size.toByte()) + bytes
    }

    fun readShortStr(b: ByteBuffer): String {
        if (!b.hasRemaining()) return ""
        val len = b.get().toInt() and 0xFF
        if (b.remaining() < len) return ""
        val bytes = ByteArray(len)
        b.get(bytes)
        return String(bytes, Charsets.UTF_8)
    }
}
