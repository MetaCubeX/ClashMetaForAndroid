package com.github.kr328.clash.service.relay

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

internal class LocalRelayServer(
    private val bindings: List<RelayBinding>,
    private val protector: SocketProtector,
    private val resolver: RelayDnsResolver,
    private val log: (String) -> Unit = {},
) : Closeable {
    private data class SegmentProfile(
        val split1: Int,
        val split2: Int,
        val splitDelayMs: Int,
        val window: Int,
        val chunk: Int,
        val chunkDelayMs: Int,
    )

    private data class UdpKey(
        val localPort: Int,
        val clientAddress: InetAddress,
        val clientPort: Int,
    )

    private data class TcpEvent(val binding: RelayBinding)

    private data class UdpEvent(val binding: RelayBinding)

    private val running = AtomicBoolean(false)
    private val workers = Executors.newCachedThreadPool(daemonThreadFactory("relay-worker"))
    private val active: MutableSet<Closeable> =
        Collections.newSetFromMap(ConcurrentHashMap<Closeable, Boolean>())
    private val udpSessions = ConcurrentHashMap<UdpKey, UdpSession>()
    private val udpLock = Any()

    @Volatile
    private var selector: Selector? = null

    @Volatile
    private var listenerThread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true))
            return

        val opened = Selector.open()
        try {
            for (binding in bindings) {
                binding.tcpServer.register(opened, SelectionKey.OP_ACCEPT, TcpEvent(binding))
                binding.udpSocket.register(opened, SelectionKey.OP_READ, UdpEvent(binding))
            }
        } catch (e: Throwable) {
            running.set(false)
            runCatching { opened.close() }
            throw e
        }

        selector = opened
        val thread = Thread({ selectLoop(opened) }, "relay-selector").apply { isDaemon = true }
        listenerThread = thread
        thread.start()
    }

    override fun close() {
        running.set(false)

        udpSessions.values.toList().forEach { it.close() }
        udpSessions.clear()

        runCatching { selector?.wakeup() }
        bindings.forEach { runCatching { it.close() } }
        runCatching { selector?.close() }

        active.toList().forEach { runCatching { it.close() } }
        active.clear()

        resolver.close()
        workers.shutdownNow()

        val thread = listenerThread
        if (thread != null && thread !== Thread.currentThread())
            runCatching { thread.join(1000L) }
    }

    private fun selectLoop(selector: Selector) {
        val udpBuffer = ByteBuffer.allocate(65535)

        while (running.get()) {
            val count = try {
                selector.select(500L)
            } catch (_: Exception) {
                if (running.get())
                    log("relay selector stopped")
                break
            }
            if (count <= 0)
                continue

            val keys = selector.selectedKeys().iterator()
            while (keys.hasNext()) {
                val key = keys.next()
                keys.remove()
                if (!key.isValid)
                    continue

                when (val attachment = key.attachment()) {
                    is TcpEvent -> if (key.isAcceptable) accept(attachment.binding)
                    is UdpEvent -> if (key.isReadable) receiveUdp(attachment.binding, udpBuffer)
                }
            }
        }
    }

    private fun accept(binding: RelayBinding) {
        val channel = try {
            binding.tcpServer.accept()
        } catch (_: IOException) {
            return
        } ?: return

        runCatching { channel.configureBlocking(true) }
        val client = channel.socket()
        active += client
        try {
            workers.execute { handleTcp(binding.mapping, client) }
        } catch (_: RejectedExecutionException) {
            closeQuietly(client)
        }
    }

    private fun receiveUdp(binding: RelayBinding, buffer: ByteBuffer) {
        buffer.clear()
        val client = try {
            binding.udpSocket.receive(buffer)
        } catch (_: IOException) {
            return
        } ?: return

        buffer.flip()
        val payload = ByteArray(buffer.remaining())
        buffer.get(payload)

        val clientAddress = client as? InetSocketAddress ?: return
        try {
            workers.execute {
                forwardUdp(binding, clientAddress.address, clientAddress.port, payload)
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun handleTcp(mapping: RelayMapping, client: Socket) {
        var upstream: Socket? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = 3000

            val cin = client.getInputStream()
            val cout = client.getOutputStream()
            val history = ByteArray(MAX_HISTORY)
            var histLen = 0

            while (histLen < PREFIX_LEN) {
                val read = cin.read(history, histLen, PREFIX_LEN - histLen)
                if (read < 0)
                    break
                histLen += read
            }
            if (histLen <= 0)
                return

            client.soTimeout = 8

            val triedAddresses = LinkedHashSet<InetAddress>()
            var stable = false
            var clientEof = false
            var streamPosition = 0
            val pollBuffer = ByteArray(16384)

            val addresses = resolver.resolve(mapping.remoteHost)
            if (addresses.isEmpty()) {
                log("relay dns failed port=${mapping.localPort}")
                return
            }

            for (attempt in 1..MAX_ATTEMPTS) {
                if (stable)
                    break

                val ordered = prioritizeUntried(addresses, triedAddresses)
                val connected = connectUpstream(ordered, mapping.remotePort)
                if (connected == null) {
                    log("relay tcp connect failed port=${mapping.localPort} attempt=$attempt")
                    Thread.sleep(40L * attempt)
                    continue
                }

                upstream = connected
                triedAddresses += connected.inetAddress
                if (triedAddresses.size >= addresses.size)
                    triedAddresses.clear()

                connected.tcpNoDelay = true
                connected.soTimeout = 8
                val uin = connected.getInputStream()
                val uout = connected.getOutputStream()
                val profile = profileForAttempt(attempt)

                var failed = false
                var gotServerData = false
                streamPosition = 0

                try {
                    writeSegmented(uout, history, 0, histLen, 0, profile)
                    streamPosition = histLen
                } catch (_: IOException) {
                    failed = true
                }

                val deadline = System.currentTimeMillis() + GUARD_MS
                while (!failed && !gotServerData && System.currentTimeMillis() < deadline) {
                    if (!clientEof && histLen < history.size) {
                        try {
                            val read = cin.read(pollBuffer)
                            if (read > 0) {
                                val room = history.size - histLen
                                val keep = minOf(read, room)
                                if (keep > 0) {
                                    System.arraycopy(pollBuffer, 0, history, histLen, keep)
                                    histLen += keep
                                }
                                try {
                                    writeSegmented(uout, pollBuffer, 0, read, streamPosition, profile)
                                    streamPosition += read
                                } catch (_: IOException) {
                                    failed = true
                                    break
                                }
                            } else if (read < 0) {
                                clientEof = true
                                runCatching { connected.shutdownOutput() }
                            }
                        } catch (_: SocketTimeoutException) {
                        } catch (_: IOException) {
                            failed = true
                            break
                        }
                    }

                    try {
                        val read = uin.read(pollBuffer)
                        if (read > 0) {
                            cout.write(pollBuffer, 0, read)
                            cout.flush()
                            gotServerData = true
                            stable = true
                            break
                        } else if (read < 0) {
                            failed = true
                            break
                        }
                    } catch (_: SocketTimeoutException) {
                    } catch (_: IOException) {
                        failed = true
                        break
                    }
                }

                if (stable)
                    break
                if (!failed && !clientEof) {
                    stable = true
                    break
                }

                closeQuietly(upstream)
                upstream = null
                log("relay tcp retry port=${mapping.localPort} attempt=$attempt")
                if (clientEof)
                    break
                Thread.sleep(30L * attempt)
            }

            val connected = upstream
            if (connected == null || !stable) {
                log("relay tcp failed port=${mapping.localPort}")
                return
            }

            val down = Thread({
                try {
                    copy(connected.getInputStream(), cout)
                } catch (_: Throwable) {
                } finally {
                    runCatching { client.shutdownOutput() }
                }
            }, "relay-down-${mapping.localPort}")
            down.isDaemon = true
            down.start()

            client.soTimeout = 0
            connected.soTimeout = 0

            try {
                copyUpload(cin, connected.getOutputStream(), streamPosition, profileForAttempt(1))
            } catch (_: IOException) {
            }
            runCatching { connected.shutdownOutput() }
            runCatching { down.join(15000L) }
        } catch (e: Throwable) {
            log("relay tcp error port=${mapping.localPort} ${e.javaClass.simpleName}")
        } finally {
            closeQuietly(upstream)
            closeQuietly(client)
        }
    }

    private fun forwardUdp(
        binding: RelayBinding,
        clientAddress: InetAddress,
        clientPort: Int,
        payload: ByteArray,
    ) {
        val key = UdpKey(binding.mapping.localPort, clientAddress, clientPort)
        var session = udpSessions[key]

        if (session == null) {
            val addresses = resolver.resolve(binding.mapping.remoteHost)
            if (addresses.isEmpty())
                return
            synchronized(udpLock) {
                session = udpSessions[key]
                if (session == null) {
                    for (address in addresses) {
                        val candidate = runCatching {
                            UdpSession(
                                key = key,
                                localChannel = binding.udpSocket,
                                remote = InetSocketAddress(address, binding.mapping.remotePort),
                            )
                        }.getOrNull()
                        if (candidate != null) {
                            udpSessions[key] = candidate
                            session = candidate
                            break
                        }
                    }
                }
            }
        }

        try {
            session?.send(payload)
        } catch (_: IOException) {
            session?.close()
        }
    }

    private inner class UdpSession(
        private val key: UdpKey,
        private val localChannel: DatagramChannel,
        remote: InetSocketAddress,
    ) : Closeable {
        private val socket = DatagramSocket(null as SocketAddress?)
        private val closed = AtomicBoolean(false)

        init {
            try {
                if (!protector.protect(socket))
                    throw IOException("failed to protect UDP upstream socket")
                socket.connect(remote)
                socket.soTimeout = UDP_IDLE_TIMEOUT_MS
                workers.execute { receiveLoop() }
            } catch (e: Throwable) {
                close()
                throw e
            }
        }

        fun send(payload: ByteArray) {
            if (!closed.get() && running.get())
                socket.send(DatagramPacket(payload, payload.size))
        }

        private fun receiveLoop() {
            val buffer = ByteArray(65535)
            try {
                while (running.get() && !closed.get()) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val response = ByteBuffer.wrap(packet.data, packet.offset, packet.length)
                    val client = InetSocketAddress(key.clientAddress, key.clientPort)
                    while (response.hasRemaining() && running.get() && !closed.get()) {
                        if (localChannel.send(response, client) == 0)
                            Thread.sleep(1L)
                    }
                }
            } catch (_: IOException) {
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                close()
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true))
                return
            if (udpSessions[key] === this)
                udpSessions.remove(key)
            runCatching { socket.close() }
        }
    }

    private fun connectUpstream(addresses: List<InetAddress>, port: Int): Socket? {
        for (address in addresses) {
            val socket = Socket()
            active += socket
            try {
                socket.tcpNoDelay = true
                if (!protector.protect(socket))
                    throw IOException("failed to protect TCP upstream socket")
                socket.connect(InetSocketAddress(address, port), 2500)
                return socket
            } catch (_: Throwable) {
                closeQuietly(socket)
            }
        }
        return null
    }

    private fun prioritizeUntried(
        addresses: List<InetAddress>,
        tried: Set<InetAddress>,
    ): List<InetAddress> {
        val result = ArrayList<InetAddress>(addresses.size)
        for (address in addresses) {
            if (address !in tried)
                result += address
        }
        for (address in addresses) {
            if (address in tried)
                result += address
        }
        return result
    }

    private fun profileForAttempt(attempt: Int): SegmentProfile {
        if (attempt <= 1)
            return SegmentProfile(2, 32, 2, 2048, 16, 4)

        val retry = arrayOf(
            intArrayOf(4, 34, 3, 2048, 8, 3),
            intArrayOf(1, 31, 2, 2048, 16, 4),
            intArrayOf(2, 17, 5, 3072, 4, 4),
            intArrayOf(3, 43, 6, 3072, 20, 5),
            intArrayOf(2, 32, 5, 2048, 16, 5),
            intArrayOf(4, 34, 4, 2048, 12, 4),
            intArrayOf(1, 31, 3, 2048, 8, 3),
            intArrayOf(2, 32, 0, 2048, 16, 2),
            intArrayOf(6, 40, 4, 2048, 12, 3),
            intArrayOf(1, 53, 6, 3072, 8, 4),
            intArrayOf(3, 33, 2, 2048, 10, 3),
            intArrayOf(2, 32, 2, 4096, 16, 4),
        )
        val p = retry[(attempt - 2) % retry.size]
        return SegmentProfile(p[0], p[1], p[2], p[3], p[4], p[5])
    }

    private fun writeSegmented(
        output: OutputStream,
        bytes: ByteArray,
        offset: Int,
        length: Int,
        streamPosition: Int,
        profile: SegmentProfile,
    ) {
        var position = 0
        while (position < length) {
            val absolute = streamPosition + position
            val chunk = when {
                absolute < profile.split1 -> minOf(profile.split1 - absolute, length - position)
                absolute < profile.split2 -> minOf(profile.split2 - absolute, length - position)
                absolute < PREFIX_LEN -> minOf(PREFIX_LEN - absolute, length - position)
                absolute < profile.window -> minOf(profile.chunk, profile.window - absolute, length - position)
                else -> length - position
            }

            output.write(bytes, offset + position, chunk)
            output.flush()
            position += chunk

            val end = streamPosition + position
            if (end < PREFIX_LEN) {
                sleepQuietly(profile.splitDelayMs)
            } else if (end < profile.window && position < length) {
                sleepQuietly(profile.chunkDelayMs)
            }
        }
    }

    private fun copyUpload(
        input: InputStream,
        output: OutputStream,
        startPosition: Int,
        profile: SegmentProfile,
    ) {
        val buffer = ByteArray(32768)
        var position = startPosition
        while (true) {
            val read = input.read(buffer)
            if (read < 0)
                break
            if (read == 0)
                continue

            if (position < profile.window) {
                writeSegmented(output, buffer, 0, read, position, profile)
            } else {
                output.write(buffer, 0, read)
                output.flush()
            }
            position += read
        }
    }

    private fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(32768)
        while (true) {
            val read = input.read(buffer)
            if (read < 0)
                break
            if (read > 0) {
                output.write(buffer, 0, read)
                output.flush()
            }
        }
    }

    private fun sleepQuietly(ms: Int) {
        if (ms <= 0)
            return
        try {
            Thread.sleep(ms.toLong())
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun closeQuietly(closeable: Closeable?) {
        if (closeable == null)
            return
        active.remove(closeable)
        runCatching { closeable.close() }
    }

    companion object {
        private const val PREFIX_LEN = 84
        private const val MAX_HISTORY = 32768
        private const val MAX_ATTEMPTS = 12
        private const val GUARD_MS = 1800L
        private const val UDP_IDLE_TIMEOUT_MS = 60_000
    }
}
