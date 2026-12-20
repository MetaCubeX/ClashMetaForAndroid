package com.github.kr328.clash.service.relay

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.IDN
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal class RelayDnsResolver(
    private val endpointsProvider: () -> List<InetSocketAddress>,
    private val protector: SocketProtector,
    private val timeoutMs: Int = 450,
    private val cacheMs: Long = 30_000L,
) : Closeable {
    private data class CacheEntry(
        val addresses: List<InetAddress>,
        val expiresAt: Long,
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val workers = Executors.newFixedThreadPool(4, daemonThreadFactory("relay-dns"))
    private val nextId = AtomicInteger(1)

    fun resolve(host: String): List<InetAddress> {
        parseLiteral(host)?.let { return listOf(it) }

        val normalized = host.trim().trimEnd('.')
        if (normalized.isEmpty())
            return emptyList()

        val now = System.currentTimeMillis()
        val cached = cache[normalized]
        if (cached != null && cached.expiresAt > now)
            return cached.addresses

        val endpoints = runCatching { endpointsProvider() }
            .getOrDefault(emptyList())
            .filter { it.address != null && it.port in 1..65535 }
            .distinct()

        if (endpoints.isEmpty())
            return cached?.addresses ?: emptyList()

        val ascii = runCatching { IDN.toASCII(normalized, IDN.ALLOW_UNASSIGNED) }
            .getOrElse { return cached?.addresses ?: emptyList() }

        val futures = endpoints.map { endpoint ->
            workers.submit(Callable {
                runCatching { queryA(ascii, endpoint) }.getOrDefault(emptyList())
            })
        }

        val addresses = LinkedHashSet<InetAddress>()
        val deadline = System.currentTimeMillis() + timeoutMs + 350L
        for (future in futures) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0) {
                future.cancel(true)
                continue
            }
            try {
                addresses += future.get(remaining, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
                future.cancel(true)
            }
        }

        if (addresses.isEmpty())
            return cached?.addresses ?: emptyList()

        val all = addresses.toList()
        val filtered = all.filterNot(::isFakeIp)
        val resolved = if (filtered.isNotEmpty()) filtered else all
        cache[normalized] = CacheEntry(resolved, now + cacheMs)
        return resolved
    }

    override fun close() {
        workers.shutdownNow()
        cache.clear()
    }

    private fun isFakeIp(address: InetAddress): Boolean {
        val bytes = address.address
        if (bytes.size != 4)
            return false
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        return first == 198 && (second and 0xfe) == 18
    }

    private fun parseLiteral(host: String): InetAddress? {
        val value = host.trim().removePrefix("[").removeSuffix("]")
        if (value.isEmpty())
            return null

        if (value.contains(':')) {
            return runCatching { InetAddress.getByName(value) }.getOrNull()
        }

        val parts = value.split('.')
        if (parts.size != 4)
            return null

        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val v = parts[i].toIntOrNull()
            if (v == null || v !in 0..255)
                return null
            bytes[i] = v.toByte()
        }

        return runCatching { InetAddress.getByAddress(bytes) }.getOrNull()
    }

    private fun queryA(host: String, endpoint: InetSocketAddress): List<InetAddress> {
        val id = nextId.getAndIncrement() and 0xffff
        val query = buildQuery(id, host, 1)
        val socket = DatagramSocket(null as SocketAddress?)
        try {
            if (!protector.protect(socket))
                throw IOException("failed to protect DNS socket")
            socket.soTimeout = timeoutMs
            socket.connect(endpoint)
            socket.send(DatagramPacket(query, query.size))

            val buffer = ByteArray(4096)
            val response = DatagramPacket(buffer, buffer.size)
            socket.receive(response)
            return parseResponse(buffer, response.length, id, 1)
        } catch (e: SocketTimeoutException) {
            return emptyList()
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun buildQuery(id: Int, host: String, type: Int): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.writeShort(id)
            data.writeShort(0x0100)
            data.writeShort(1)
            data.writeShort(0)
            data.writeShort(0)
            data.writeShort(0)

            for (label in host.split('.')) {
                val bytes = label.toByteArray(StandardCharsets.US_ASCII)
                if (bytes.isEmpty() || bytes.size > 63)
                    throw IOException("invalid hostname label")
                data.writeByte(bytes.size)
                data.write(bytes)
            }
            data.writeByte(0)
            data.writeShort(type)
            data.writeShort(1)
        }
        return out.toByteArray()
    }

    private fun parseResponse(
        buffer: ByteArray,
        length: Int,
        expectedId: Int,
        expectedType: Int,
    ): List<InetAddress> {
        if (length < 12)
            throw IOException("DNS response too short")
        if (u16(buffer, 0) != expectedId)
            throw IOException("DNS response id mismatch")

        val flags = u16(buffer, 2)
        if ((flags and 0x8000) == 0)
            throw IOException("DNS packet is not a response")
        if ((flags and 0x000f) != 0)
            return emptyList()

        val questions = u16(buffer, 4)
        val answers = u16(buffer, 6)
        var cursor = 12

        repeat(questions) {
            cursor = skipName(buffer, length, cursor)
            if (cursor + 4 > length)
                throw IOException("DNS question truncated")
            cursor += 4
        }

        val result = ArrayList<InetAddress>()
        repeat(answers) {
            cursor = skipName(buffer, length, cursor)
            if (cursor + 10 > length)
                throw IOException("DNS answer truncated")

            val type = u16(buffer, cursor)
            val klass = u16(buffer, cursor + 2)
            val dataLength = u16(buffer, cursor + 8)
            cursor += 10
            if (cursor + dataLength > length)
                throw IOException("DNS rdata truncated")

            if (type == expectedType && klass == 1 && dataLength == 4) {
                val address = buffer.copyOfRange(cursor, cursor + 4)
                runCatching { InetAddress.getByAddress(address) }.getOrNull()?.let(result::add)
            }
            cursor += dataLength
        }

        return result
    }

    private fun skipName(buffer: ByteArray, length: Int, start: Int): Int {
        var cursor = start
        var guard = 0
        while (guard++ < 128) {
            if (cursor >= length)
                throw IOException("DNS name truncated")
            val len = buffer[cursor].toInt() and 0xff
            if (len == 0)
                return cursor + 1
            if ((len and 0xc0) == 0xc0) {
                if (cursor + 1 >= length)
                    throw IOException("DNS pointer truncated")
                return cursor + 2
            }
            if (len > 63 || cursor + 1 + len > length)
                throw IOException("DNS label truncated")
            cursor += 1 + len
        }
        throw IOException("DNS name loop")
    }

    private fun u16(buffer: ByteArray, offset: Int): Int {
        return ((buffer[offset].toInt() and 0xff) shl 8) or (buffer[offset + 1].toInt() and 0xff)
    }
}
