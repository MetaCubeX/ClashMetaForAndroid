package com.github.kr328.clash.service.relay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.atomic.AtomicInteger

class LocalRelayServerTest {
    private class CountingProtector : SocketProtector {
        val tcpCalls = AtomicInteger()
        val udpCalls = AtomicInteger()

        override fun protect(socket: Socket): Boolean {
            tcpCalls.incrementAndGet()
            return true
        }

        override fun protect(socket: DatagramSocket): Boolean {
            udpCalls.incrementAndGet()
            return true
        }
    }

    @Test
    fun forwardsTcpAndProtectsUpstreamSocket() {
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val echoThread = Thread {
            runCatching {
                upstream.accept().use { accepted ->
                    val input = accepted.getInputStream()
                    val output = accepted.getOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0)
                            break
                        output.write(buffer, 0, read)
                        output.flush()
                    }
                    accepted.shutdownOutput()
                }
            }
        }.apply { isDaemon = true; start() }

        val protector = CountingProtector()
        val binding = RelayBindingAllocator.allocate(
            RelayMapping("echo", 0, "127.0.0.1", upstream.localPort)
        )
        val resolver = RelayDnsResolver({ emptyList() }, protector)
        val relay = LocalRelayServer(listOf(binding), protector, resolver)

        try {
            relay.start()

            val payload = ByteArray(1024) { index -> (index % 251).toByte() }
            val received = ByteArray(payload.size)
            Socket().use { client ->
                client.connect(InetSocketAddress("127.0.0.1", binding.mapping.localPort), 3000)
                client.soTimeout = 5000
                client.getOutputStream().write(payload)
                client.getOutputStream().flush()
                client.shutdownOutput()

                var offset = 0
                val input = client.getInputStream()
                while (offset < received.size) {
                    val read = input.read(received, offset, received.size - offset)
                    if (read < 0)
                        break
                    offset += read
                }
                assertEquals(received.size, offset)
            }

            assertArrayEquals(payload, received)
            assertTrue(protector.tcpCalls.get() > 0)
        } finally {
            relay.close()
            runCatching { upstream.close() }
        }
    }

    @Test
    fun forwardsUdpAndProtectsUpstreamSocket() {
        val upstream = DatagramSocket(null as SocketAddress?)
        upstream.bind(InetSocketAddress("127.0.0.1", 0))
        upstream.soTimeout = 5000
        val echoThread = Thread {
            runCatching {
                val buffer = ByteArray(4096)
                val packet = DatagramPacket(buffer, buffer.size)
                upstream.receive(packet)
                upstream.send(
                    DatagramPacket(packet.data, packet.offset, packet.length, packet.address, packet.port)
                )
            }
        }.apply { isDaemon = true; start() }

        val protector = CountingProtector()
        val binding = RelayBindingAllocator.allocate(
            RelayMapping("echo-udp", 0, "127.0.0.1", upstream.localPort)
        )
        val resolver = RelayDnsResolver({ emptyList() }, protector)
        val relay = LocalRelayServer(listOf(binding), protector, resolver)

        try {
            relay.start()

            val payload = "relay-udp-check".toByteArray()
            val client = DatagramSocket(null as SocketAddress?)
            client.bind(InetSocketAddress("127.0.0.1", 0))
            client.soTimeout = 5000
            client.connect(InetSocketAddress("127.0.0.1", binding.mapping.localPort))
            client.send(DatagramPacket(payload, payload.size))

            val response = DatagramPacket(ByteArray(4096), 4096)
            client.receive(response)
            client.close()

            val actual = response.data.copyOfRange(response.offset, response.offset + response.length)
            assertArrayEquals(payload, actual)
            assertTrue(protector.udpCalls.get() > 0)
        } finally {
            relay.close()
            runCatching { upstream.close() }
        }
    }
}
