package com.github.kr328.clash.service.relay

import java.io.Closeable
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.channels.DatagramChannel
import java.nio.channels.ServerSocketChannel
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

internal interface SocketProtector {
    fun protect(socket: Socket): Boolean

    fun protect(socket: DatagramSocket): Boolean
}

internal class RelayBinding(
    val mapping: RelayMapping,
    val tcpServer: ServerSocketChannel,
    val udpSocket: DatagramChannel,
) : Closeable {
    override fun close() {
        runCatching { tcpServer.close() }
        runCatching { udpSocket.close() }
    }
}

internal object RelayBindingAllocator {
    private const val MAX_ATTEMPTS = 64

    fun allocate(mapping: RelayMapping): RelayBinding {
        val loopback = InetAddress.getByName("127.0.0.1")
        var lastError: Throwable? = null

        repeat(MAX_ATTEMPTS) {
            val tcp = ServerSocketChannel.open()
            try {
                val tcpSocket = tcp.socket()
                tcpSocket.reuseAddress = true
                tcpSocket.bind(InetSocketAddress(loopback, 0), 128)
                val port = tcpSocket.localPort

                val udp = DatagramChannel.open()
                try {
                    val udpSocket = udp.socket()
                    udpSocket.reuseAddress = true
                    udpSocket.bind(InetSocketAddress(loopback, port))
                    tcp.configureBlocking(false)
                    udp.configureBlocking(false)
                    return RelayBinding(mapping.copy(localPort = port), tcp, udp)
                } catch (e: Throwable) {
                    lastError = e
                    runCatching { udp.close() }
                    runCatching { tcp.close() }
                }
            } catch (e: Throwable) {
                lastError = e
                runCatching { tcp.close() }
            }
        }

        throw IOException("failed to allocate a loopback relay port", lastError)
    }
}

internal fun daemonThreadFactory(prefix: String): ThreadFactory {
    val counter = AtomicInteger()
    return ThreadFactory { runnable ->
        Thread(runnable, "$prefix-${counter.incrementAndGet()}").apply {
            isDaemon = true
        }
    }
}
