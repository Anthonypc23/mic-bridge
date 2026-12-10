package io.github.anthonypc23.micbridge

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.sin

/**
 * Testa o cliente Kotlin contra o app de PC (Rust) de verdade, rodando nesta máquina.
 * Só roda com a variável MICBRIDGE_PC_TEST=1 e o mic-bridge.exe aberto.
 */
class PcIntegrationTest {

    private fun runAgainstPc(mode: Mode, seconds: Int): List<ConnState> {
        assumeTrue(System.getenv("MICBRIDGE_PC_TEST") == "1")
        val states = CopyOnWriteArrayList<ConnState>()
        val client = PcClient(
            deviceName = "Teste Kotlin ($mode)",
            mode = { mode },
            manualIp = { if (mode == Mode.WIFI) "127.0.0.1" else "" },
            lastPcIp = { "" },
            saveLastPcIp = {},
            broadcastAddresses = { emptyList() },
            onState = { states += it; println("estado: $it") },
            log = { println("log: $it") },
        )
        val control = Thread { client.run() }.apply { start() }

        // Espera conectar
        val t0 = System.currentTimeMillis()
        while (states.none { it is ConnState.Connected } && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20)
        assertTrue("não conectou: $states", states.any { it is ConnState.Connected })

        // Envia um tom de 440 Hz em tempo real (pacotes de 10 ms)
        val pcm = ByteArray(Protocol.FRAMES_PER_PACKET * 2)
        val buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        var phase = 0.0
        val start = System.nanoTime()
        val packets = seconds * 100
        for (i in 0 until packets) {
            buf.clear()
            repeat(Protocol.FRAMES_PER_PACKET) {
                buf.putShort((sin(phase) * 0.3 * 32767).toInt().toShort())
                phase += 2 * PI * 440 / Protocol.SAMPLE_RATE
            }
            client.sendAudio(pcm, pcm.size)
            val due = start + (i + 1) * 10_000_000L
            val wait = due - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
        }
        client.stop()
        control.join(3000)
        return states
    }

    @Test
    fun wifiUdp() {
        val states = runAgainstPc(Mode.WIFI, 3)
        assertTrue("sem medição de latência: $states", states.any { it is ConnState.Connected && it.rttMs != null })
        assertTrue(states.none { it is ConnState.Reconnecting || it is ConnState.Error })
    }

    /** Com MICBRIDGE_RECONNECT_TEST=1, um script derruba e religa o PC no meio do teste. */
    @Test
    fun reconnectsAfterPcRestart() {
        assumeTrue(System.getenv("MICBRIDGE_RECONNECT_TEST") == "1")
        val states = runAgainstPc(Mode.WIFI, 14)
        val lost = states.indexOfFirst { it is ConnState.Reconnecting }
        assertTrue("não detectou a queda: $states", lost >= 0)
        assertTrue("não reconectou: $states", states.drop(lost).any { it is ConnState.Connected })
    }

    @Test
    fun usbTcp() {
        val states = runAgainstPc(Mode.USB, 3)
        assertTrue(states.any { it is ConnState.Connected && it.via == Via.USB })
        assertTrue(states.none { it is ConnState.Reconnecting || it is ConnState.Error })
    }
}
