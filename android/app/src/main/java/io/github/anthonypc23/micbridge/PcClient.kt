package io.github.anthonypc23.micbridge

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Cliente do protocolo (Kotlin puro, sem APIs do Android, para poder ser testado no PC).
 *
 * Loop de controle: encontra o PC (USB e/ou Wi-Fi), faz HELLO, mantém a sessão com
 * ping/pong e reconecta sozinho se a conexão cair.
 */
class PcClient(
    private val deviceName: String,
    private val mode: () -> Mode,
    private val manualIp: () -> String,
    private val lastPcIp: () -> String,
    private val saveLastPcIp: (String) -> Unit,
    private val broadcastAddresses: () -> List<InetAddress>,
    private val onState: (ConnState) -> Unit,
    private val log: (String) -> Unit = {},
) {
    companion object {
        const val PEER_TIMEOUT_MS = 3000L
        const val PING_INTERVAL_MS = 1000L
    }

    @Volatile
    private var transport: Transport? = null
    private var seq = 0
    private var timestamp = 0
    private val clock0 = System.nanoTime()
    private fun nowMs(): Int = ((System.nanoTime() - clock0) / 1_000_000).toInt()

    @Volatile
    var running = false
        private set

    /** Bloqueia até [stop] ser chamado. */
    fun run() {
        running = true
        onState(ConnState.Searching(mode()))
        while (running) {
            val t = try {
                connect()
            } catch (e: IOException) {
                log("connect: $e")
                null
            }
            if (t == null) {
                if (running) sleepQuietly(700)
                continue
            }
            session(t)
            if (running) {
                onState(ConnState.Reconnecting)
                sleepQuietly(300)
            }
        }
        onState(ConnState.Idle)
    }

    fun stop() {
        running = false
        transport?.let { t ->
            runCatching { t.send(Protocol.encode(Protocol.BYE)) }
            runCatching { t.close() }
        }
        transport = null
    }

    /** Chamado pela thread de captura a cada 10 ms. */
    fun sendAudio(pcm: ByteArray, len: Int) {
        val t = transport ?: return
        val pkt = Protocol.encode(Protocol.AUDIO, seq, timestamp, pcm, len)
        seq++
        timestamp += len / 2
        try {
            t.send(pkt)
        } catch (_: IOException) {
            // A thread de controle detecta a queda e reconecta.
        }
    }

    private fun session(t: Transport) {
        var lastRx = System.currentTimeMillis()
        var lastPing = 0L
        // O nome do PC veio no HELLO_ACK (guardado pelo handshake em pendingPcName).
        var connected = ConnState.Connected(pendingPcName, t.via, t.pcAddress)
        transport = t
        onState(connected)
        log("conectado a ${connected.pcName} via ${t.via} (${t.pcAddress})")
        try {
            while (running) {
                val now = System.currentTimeMillis()
                if (now - lastPing >= PING_INTERVAL_MS) {
                    t.send(Protocol.encode(Protocol.PING, timestamp = nowMs()))
                    lastPing = now
                }
                val p = t.receive(200)
                if (p != null) {
                    lastRx = System.currentTimeMillis()
                    when (p.type) {
                        Protocol.PING -> t.send(Protocol.encode(Protocol.PONG, timestamp = p.timestamp))
                        Protocol.PONG -> {
                            val rtt = nowMs() - p.timestamp
                            if (rtt in 0..10_000 && connected.rttMs != rtt) {
                                connected = connected.copy(rttMs = rtt)
                                onState(connected)
                            }
                        }
                    }
                }
                if (System.currentTimeMillis() - lastRx > PEER_TIMEOUT_MS) {
                    log("sem resposta do PC há ${PEER_TIMEOUT_MS} ms")
                    break
                }
            }
        } catch (e: IOException) {
            log("sessão: $e")
        } finally {
            transport = null
            if (running) runCatching { t.close() }
        }
    }

    @Volatile
    private var pendingPcName = ""

    private fun connect(): Transport? {
        val m = mode()
        if (m == Mode.AUTO || m == Mode.USB) {
            tryUsb()?.let { return it }
            if (m == Mode.USB) {
                onState(ConnState.Searching(m))
                return null
            }
        }
        return tryWifi()
    }

    private fun tryUsb(): Transport? {
        val s = Socket()
        return try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), Protocol.AUDIO_PORT), 300)
            val t = TcpTransport(s)
            if (handshake(t)) t else { t.close(); null }
        } catch (_: IOException) {
            runCatching { s.close() }
            null
        }
    }

    private fun tryWifi(): Transport? {
        val socket = DatagramSocket()
        try {
            socket.broadcast = true
            val manual = manualIp().trim()
            val pc: InetSocketAddress = if (manual.isNotEmpty()) {
                InetSocketAddress(InetAddress.getByName(manual), Protocol.AUDIO_PORT)
            } else {
                discover(socket) ?: run {
                    socket.close()
                    onState(ConnState.Searching(mode()))
                    return null
                }
            }
            val t = UdpTransport(socket, pc)
            if (handshake(t)) {
                saveLastPcIp(pc.address.hostAddress ?: "")
                return t
            }
            t.close()
            return null
        } catch (e: IOException) {
            socket.close()
            throw e
        }
    }

    /** Manda DISCOVER em broadcast (e para o último IP conhecido) e espera a resposta. */
    private fun discover(socket: DatagramSocket): InetSocketAddress? {
        val msg = Protocol.encode(Protocol.DISCOVER)
        val targets = buildList {
            add(InetAddress.getByName("255.255.255.255"))
            addAll(broadcastAddresses())
            lastPcIp().takeIf { it.isNotEmpty() }?.let { runCatching { InetAddress.getByName(it) }.getOrNull()?.let(::add) }
        }.distinct()
        for (addr in targets) {
            runCatching { socket.send(DatagramPacket(msg, msg.size, addr, Protocol.DISCOVERY_PORT)) }
        }
        val buf = ByteArray(1024)
        val deadline = System.currentTimeMillis() + 1000
        while (running) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) return null
            socket.soTimeout = left.toInt()
            val dp = DatagramPacket(buf, buf.size)
            try {
                socket.receive(dp)
            } catch (_: SocketTimeoutException) {
                return null
            }
            val p = Protocol.parse(buf, dp.length) ?: continue
            if (p.type != Protocol.DISCOVER_REPLY || p.payload.remaining() < 2) continue
            val port = p.payload.short.toInt() and 0xFFFF
            val name = Protocol.readShortStr(p.payload)
            log("PC encontrado: $name em ${dp.address.hostAddress}:$port")
            return InetSocketAddress(dp.address, port)
        }
        return null
    }

    /** Envia HELLO e espera HELLO_ACK (3 tentativas). */
    private fun handshake(t: Transport): Boolean {
        val hello = Protocol.hello(deviceName)
        repeat(3) {
            if (!running) return false
            t.send(hello)
            val deadline = System.currentTimeMillis() + 700
            while (System.currentTimeMillis() < deadline) {
                val p = t.receive((deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)) ?: continue
                if (p.type != Protocol.HELLO_ACK || !p.payload.hasRemaining()) continue
                val result = p.payload.get().toInt() and 0xFF
                val name = Protocol.readShortStr(p.payload)
                when (result) {
                    Protocol.RESULT_OK -> {
                        pendingPcName = name.ifEmpty { "PC" }
                        seq = 0
                        timestamp = 0
                        return true
                    }
                    Protocol.RESULT_INCOMPATIBLE_VERSION -> {
                        onState(ConnState.Error("Versão incompatível com o PC ($name). Atualize os dois apps."))
                        sleepQuietly(5000)
                        return false
                    }
                    else -> {
                        onState(ConnState.Error("O PC recusou o formato de áudio."))
                        sleepQuietly(5000)
                        return false
                    }
                }
            }
        }
        return false
    }

    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
        }
    }
}

/** Converte PCM 16-bit em um nível de 0 a 1 (pico). */
fun peakLevel(pcm: ByteArray, len: Int): Float {
    val b = ByteBuffer.wrap(pcm, 0, len).order(ByteOrder.LITTLE_ENDIAN)
    var peak = 0
    while (b.remaining() >= 2) {
        val v = kotlin.math.abs(b.short.toInt())
        if (v > peak) peak = v
    }
    return (peak / 32768f).coerceIn(0f, 1f)
}
