package io.github.anthonypc23.micbridge

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

enum class Via { WIFI, USB }

/** Um canal com o PC: UDP (Wi-Fi) ou TCP (USB via adb reverse). */
interface Transport : Closeable {
    val via: Via
    val pcAddress: String

    /** Envia um pacote. Pode ser chamado de várias threads. */
    @Throws(IOException::class)
    fun send(bytes: ByteArray)

    /** Recebe um pacote, ou `null` se o tempo acabou. Lança IOException se o canal fechou. */
    @Throws(IOException::class)
    fun receive(timeoutMs: Int): Protocol.Packet?
}

class UdpTransport(private val socket: DatagramSocket, private val pc: InetSocketAddress) : Transport {
    override val via = Via.WIFI
    override val pcAddress: String = pc.address.hostAddress ?: pc.hostString
    private val rxBuf = ByteArray(2048)

    override fun send(bytes: ByteArray) {
        socket.send(DatagramPacket(bytes, bytes.size, pc))
    }

    override fun receive(timeoutMs: Int): Protocol.Packet? {
        socket.soTimeout = timeoutMs.coerceAtLeast(1)
        val dp = DatagramPacket(rxBuf, rxBuf.size)
        while (true) {
            try {
                socket.receive(dp)
            } catch (_: SocketTimeoutException) {
                return null
            }
            // Só aceita pacotes do PC com quem estamos conectados.
            if (dp.address == pc.address) return Protocol.parse(rxBuf.copyOf(dp.length), dp.length)
        }
    }

    override fun close() = socket.close()
}

class TcpTransport(private val socket: Socket) : Transport {
    override val via = Via.USB
    override val pcAddress = "USB"
    private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val output: OutputStream = socket.getOutputStream()
    private val lenBuf = ByteArray(2)

    override fun send(bytes: ByteArray) {
        synchronized(output) {
            output.write(byteArrayOf((bytes.size and 0xFF).toByte(), (bytes.size shr 8 and 0xFF).toByte()))
            output.write(bytes)
            output.flush()
        }
    }

    override fun receive(timeoutMs: Int): Protocol.Packet? {
        socket.soTimeout = timeoutMs.coerceAtLeast(1)
        try {
            input.readFully(lenBuf)
        } catch (_: SocketTimeoutException) {
            return null
        }
        // Depois de ler o tamanho, o resto do pacote chega logo: espera mais.
        socket.soTimeout = 2000
        val len = (lenBuf[0].toInt() and 0xFF) or ((lenBuf[1].toInt() and 0xFF) shl 8)
        val buf = ByteArray(len)
        input.readFully(buf)
        return Protocol.parse(buf, len)
    }

    override fun close() = socket.close()
}
