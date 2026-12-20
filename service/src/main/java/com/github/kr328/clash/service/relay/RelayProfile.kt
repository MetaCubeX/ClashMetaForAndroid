package com.github.kr328.clash.service.relay

import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.representer.Representer
import java.io.Reader
import java.io.StringReader
import java.net.InetAddress
import java.net.InetSocketAddress

internal data class RelayMapping(
    val proxyName: String,
    val localPort: Int,
    val remoteHost: String,
    val remotePort: Int,
)

internal data class RelayRewriteResult(
    val yaml: String,
    val mappings: List<RelayMapping>,
    val dnsListen: String?,
)

internal object RelayProfileRewriter {
    const val DEFAULT_DNS_LISTEN = "127.0.0.1:1053"

    data class EligibleProxy(
        val index: Int,
        val name: String,
        val server: String,
        val port: Int,
    )

    fun parse(yamlText: String): MutableMap<Any?, Any?> {
        val root = createYaml().load<Any?>(SurrogateSafeReader(StringReader(yamlText)))
        @Suppress("UNCHECKED_CAST")
        return root as? MutableMap<Any?, Any?>
            ?: throw IllegalArgumentException("config root must be a mapping")
    }

    // Only plain Shadowsocks and plain TCP VMess need first-packet fragmentation.
    // TLS, WebSocket and nodes with an existing dialer-proxy are kept as-is.
    fun findEligibleProxies(document: Map<Any?, Any?>): List<EligibleProxy> {
        val proxies = document["proxies"] as? List<*> ?: return emptyList()
        val result = ArrayList<EligibleProxy>()

        proxies.forEachIndexed { index, item ->
            val proxy = item as? Map<*, *> ?: return@forEachIndexed
            val name = (proxy["name"] as? String)?.trim().orEmpty()
            val server = (proxy["server"] as? String)?.trim().orEmpty()
            val type = (proxy["type"] as? String)?.trim()?.lowercase().orEmpty()
            val port = proxy["port"].asPort() ?: return@forEachIndexed

            if (name.isEmpty() || server.isEmpty() || isLoopbackHost(server))
                return@forEachIndexed

            val dialerProxy = (proxy["dialer-proxy"] as? String)?.trim().orEmpty()
            if (dialerProxy.isNotEmpty())
                return@forEachIndexed

            if (!isPlainProxy(proxy, type))
                return@forEachIndexed

            result += EligibleProxy(index, name, server, port)
        }

        return result
    }

    @Suppress("UNCHECKED_CAST")
    fun rewrite(
        document: MutableMap<Any?, Any?>,
        eligible: List<EligibleProxy>,
        localPorts: List<Int>,
    ): RelayRewriteResult {
        require(eligible.size == localPorts.size) { "port count does not match eligible proxies" }

        val proxies = (document["proxies"] as? MutableList<*>)
            ?: throw IllegalArgumentException("proxies must be a list")

        val mappings = ArrayList<RelayMapping>(eligible.size)
        eligible.forEachIndexed { i, proxy ->
            val localPort = localPorts[i]
            require(localPort in 1..65535) { "invalid local port $localPort" }

            val source = proxies[proxy.index] as? Map<*, *>
                ?: throw IllegalArgumentException("proxy at index ${proxy.index} is not a mapping")
            val target = LinkedHashMap<Any?, Any?>().apply { putAll(source) }
            target["server"] = "127.0.0.1"
            target["port"] = localPort
            (proxies as MutableList<Any?>)[proxy.index] = target

            mappings += RelayMapping(
                proxyName = proxy.name,
                localPort = localPort,
                remoteHost = proxy.server,
                remotePort = proxy.port,
            )
        }

        val dnsListen = if (mappings.isNotEmpty()) {
            prepareDns(document)
        } else {
            null
        }

        return RelayRewriteResult(
            yaml = createYaml().dump(document),
            mappings = mappings,
            dnsListen = dnsListen,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun prepareDns(document: MutableMap<Any?, Any?>): String? {
        val dns = document["dns"] as? MutableMap<Any?, Any?> ?: return null
        if (!dns["enable"].asBoolean(false))
            return null

        val existing = (dns["listen"] as? String)?.trim().orEmpty()
        val listen = if (parseDnsListenAddress(existing) != null) existing else DEFAULT_DNS_LISTEN
        dns["listen"] = listen
        return listen
    }

    private fun isPlainProxy(proxy: Map<*, *>, type: String): Boolean {
        return when (type) {
            "ss", "shadowsocks" -> {
                (proxy["plugin"] as? String).isNullOrBlank() && proxy["plugin-opts"] == null
            }
            "vmess" -> {
                val tls = proxy["tls"].asBoolean(false)
                val network = (proxy["network"] as? String)?.trim()?.lowercase() ?: "tcp"
                !tls &&
                    network == "tcp" &&
                    proxy["ws-opts"] == null &&
                    proxy["http-opts"] == null &&
                    proxy["h2-opts"] == null &&
                    proxy["grpc-opts"] == null
            }
            else -> false
        }
    }

    private fun isLoopbackHost(host: String): Boolean {
        val value = host.trim().lowercase()
        return value == "localhost" || value == "::1" || value == "[::1]" || value.startsWith("127.")
    }

    private fun Any?.asPort(): Int? = when (this) {
        is Number -> {
            val value = toInt()
            if (value in 1..65535 && toDouble() == value.toDouble()) value else null
        }
        is String -> trim().toIntOrNull()?.takeIf { it in 1..65535 }
        else -> null
    }

    private fun Any?.asBoolean(defaultValue: Boolean): Boolean = when (this) {
        is Boolean -> this
        is Number -> toInt() != 0
        is String -> when (trim().lowercase()) {
            "true", "yes", "on", "1" -> true
            "false", "no", "off", "0" -> false
            else -> defaultValue
        }
        else -> defaultValue
    }

    private fun createYaml(): Yaml {
        val loader = LoaderOptions().apply {
            maxAliasesForCollections = 64
            nestingDepthLimit = 80
            codePointLimit = 16 * 1024 * 1024
        }
        val dumper = DumperOptions().apply {
            defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
            isPrettyFlow = true
            indent = 2
            indicatorIndent = 0
            isAllowUnicode = true
            width = 4096
        }
        return Yaml(SafeConstructor(loader), Representer(dumper), dumper, loader)
    }
}

internal fun parseDnsListenAddress(value: String?): InetSocketAddress? {
    val raw = value?.trim().orEmpty()
    if (raw.isEmpty())
        return null

    val host: String
    val portText: String

    if (raw.all { it.isDigit() }) {
        host = ""
        portText = raw
    } else if (raw.startsWith("[")) {
        val close = raw.indexOf(']')
        if (close < 0 || close + 2 > raw.length || raw[close + 1] != ':')
            return null
        host = raw.substring(1, close)
        portText = raw.substring(close + 2)
    } else {
        val colon = raw.lastIndexOf(':')
        if (colon < 0)
            return null
        host = raw.substring(0, colon)
        portText = raw.substring(colon + 1)
    }

    val port = portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    val queryHost = when (host) {
        "", "0.0.0.0" -> "127.0.0.1"
        "::" -> "::1"
        else -> host
    }

    if (queryHost != "127.0.0.1" && queryHost != "::1" && !isIpLiteral(queryHost))
        return null

    return runCatching {
        InetSocketAddress(InetAddress.getByName(queryHost), port)
    }.getOrNull()
}

private fun isIpLiteral(host: String): Boolean {
    if (host.contains(':'))
        return true
    val parts = host.split('.')
    return parts.size == 4 && parts.all { part ->
        val value = part.toIntOrNull()
        value != null && value in 0..255
    }
}


// SnakeYAML 2.3 is the last Java 7-compatible release without Android 26's Base64.
// Its StreamReader fails when a 1024-char read ends on a high surrogate, so keep pairs together.
private class SurrogateSafeReader(private val delegate: StringReader) : Reader() {
    private var pending = -1

    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        if (len == 0)
            return 0

        var count = 0
        if (pending >= 0) {
            cbuf[off] = pending.toChar()
            pending = -1
            count = 1
            if (len == 1)
                return 1
        }

        val read = delegate.read(cbuf, off + count, len - count)
        if (read < 0)
            return if (count > 0) count else -1
        count += read

        if (Character.isHighSurrogate(cbuf[off + count - 1])) {
            if (count < len) {
                val extra = delegate.read()
                if (extra >= 0) {
                    cbuf[off + count] = extra.toChar()
                    count++
                }
            } else if (len > 1) {
                pending = cbuf[off + count - 1].code
                count--
            } else {
                val extra = delegate.read()
                if (extra >= 0)
                    pending = extra
            }
        }

        return count
    }

    override fun close() {
        delegate.close()
    }
}
