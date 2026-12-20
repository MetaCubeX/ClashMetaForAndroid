package com.github.kr328.clash.service.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.atomic.AtomicInteger

class RelayDnsResolverTest {
    private class CountingProtector : SocketProtector {
        val udpCalls = AtomicInteger()

        override fun protect(socket: Socket): Boolean = true

        override fun protect(socket: DatagramSocket): Boolean {
            udpCalls.incrementAndGet()
            return true
        }
    }

    @Test
    fun resolvesFromMultipleEndpointsAndFiltersFakeIp() {
        val fakeServer = DnsServer(byteArrayOf(198.toByte(), 18, 0, 1))
        val realServer = DnsServer(byteArrayOf(1, 2, 3, 4))
        val protector = CountingProtector()
        val resolver = RelayDnsResolver(
            endpointsProvider = {
                listOf(
                    InetSocketAddress("127.0.0.1", fakeServer.port),
                    InetSocketAddress("127.0.0.1", realServer.port),
                )
            },
            protector = protector,
        )

        try {
            val addresses = resolver.resolve("node.example")
            assertEquals(listOf("1.2.3.4"), addresses.map { it.hostAddress })
            assertTrue(protector.udpCalls.get() >= 2)
        } finally {
            resolver.close()
            fakeServer.close()
            realServer.close()
        }
    }

    private class DnsServer(private val answer: ByteArray) : Closeable {
        private val socket = DatagramSocket(null as SocketAddress?).apply {
            bind(InetSocketAddress("127.0.0.1", 0))
            soTimeout = 5000
        }

        val port: Int
            get() = socket.localPort

        private val thread = Thread {
            runCatching {
                val query = ByteArray(512)
                val packet = DatagramPacket(query, query.size)
                socket.receive(packet)

                val questionEnd = findQuestionEnd(query)
                val response = ByteArray(questionEnd + 16)
                System.arraycopy(query, 0, response, 0, questionEnd)

                response[2] = 0x81.toByte()
                response[3] = 0x80.toByte()
                response[4] = 0
                response[5] = 1
                response[6] = 0
                response[7] = 1
                response[8] = 0
                response[9] = 0
                response[10] = 0
                response[11] = 0

                var cursor = questionEnd
                response[cursor++] = 0xC0.toByte()
                response[cursor++] = 0x0C
                response[cursor++] = 0
                response[cursor++] = 1
                response[cursor++] = 0
                response[cursor++] = 1
                response[cursor++] = 0
                response[cursor++] = 0
                response[cursor++] = 0
                response[cursor++] = 60
                response[cursor++] = 0
                response[cursor++] = 4
                System.arraycopy(answer, 0, response, cursor, answer.size)

                socket.send(DatagramPacket(response, response.size, packet.address, packet.port))
            }
        }.apply {
            isDaemon = true
            start()
        }

        override fun close() {
            socket.close()
        }

        private fun findQuestionEnd(query: ByteArray): Int {
            var cursor = 12
            while (true) {
                val length = query[cursor].toInt() and 0xff
                cursor++
                if (length == 0)
                    break
                cursor += length
            }
            return cursor + 4
        }
    }
}
