package io.github.anthonypc23.micbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProtocolTest {

    @Test
    fun helloLayoutMatchesSpec() {
        val b = Protocol.hello("Galaxy")
        // cabeçalho
        assertEquals('M'.code.toByte(), b[0])
        assertEquals('B'.code.toByte(), b[1])
        assertEquals(Protocol.VERSION.toByte(), b[2])
        assertEquals(Protocol.HELLO.toByte(), b[3])
        // payload: u32 48000 LE, canais, formato, nome
        val p = Protocol.parse(b, b.size)!!
        assertEquals(48_000, p.payload.int)
        assertEquals(1, p.payload.get().toInt())
        assertEquals(Protocol.FORMAT_PCM_S16LE, p.payload.get().toInt())
        assertEquals("Galaxy", Protocol.readShortStr(p.payload))
    }

    @Test
    fun audioRoundtrip() {
        val pcm = ByteArray(960) { it.toByte() }
        val b = Protocol.encode(Protocol.AUDIO, seq = 7, timestamp = 3360, payload = pcm)
        val p = Protocol.parse(b, b.size)!!
        assertEquals(Protocol.AUDIO, p.type)
        assertEquals(7, p.seq)
        assertEquals(3360, p.timestamp)
        assertEquals(960, p.payload.remaining())
    }

    @Test
    fun rejectsGarbage() {
        assertNull(Protocol.parse("hello world!".toByteArray(), 12))
        assertNull(Protocol.parse(byteArrayOf('M'.code.toByte(), 'B'.code.toByte()), 2))
        assertNotNull(Protocol.parse(Protocol.encode(Protocol.PING), Protocol.HEADER_LEN))
    }

    @Test
    fun peakLevel() {
        val pcm = byteArrayOf(0, 0, 0xFF.toByte(), 0x3F) // 0 e 16383
        assertEquals(0.5f, peakLevel(pcm, pcm.size), 0.01f)
    }
}
