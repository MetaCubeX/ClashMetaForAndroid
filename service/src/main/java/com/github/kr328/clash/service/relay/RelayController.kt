package com.github.kr328.clash.service.relay

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets

internal class RelayController(
    private val rootDir: File,
    private val protector: SocketProtector,
    private val systemDnsProvider: () -> List<InetSocketAddress> = { emptyList() },
    private val log: (String) -> Unit = {},
) : Closeable {
    private val lock = Any()
    private var server: LocalRelayServer? = null

    fun prepare(profileDir: File): File = synchronized(lock) {
        try {
            prepareLocked(profileDir)
        } catch (e: Exception) {
            stopServerLocked()
            rootDir.deleteRecursively()
            log("relay: prepare failed (${e.javaClass.simpleName})")
            profileDir
        }
    }

    private fun prepareLocked(profileDir: File): File {
        val sourceConfig = File(profileDir, CONFIG_FILE_NAME)
        if (!sourceConfig.isFile) {
            stopServerLocked()
            rootDir.deleteRecursively()
            log("relay: config.yaml not found")
            return profileDir
        }

        val document = RelayProfileRewriter.parse(sourceConfig.readText(StandardCharsets.UTF_8))
        val eligible = RelayProfileRewriter.findEligibleProxies(document)
        if (eligible.isEmpty()) {
            stopServerLocked()
            rootDir.deleteRecursively()
            log("relay: no plain SS/VMess proxies")
            return profileDir
        }

        rootDir.deleteRecursively()
        if (!rootDir.mkdirs() && !rootDir.isDirectory)
            throw IOException("failed to create relay profile directory")
        profileDir.copyRecursively(rootDir, overwrite = true)

        val bindings = ArrayList<RelayBinding>(eligible.size)
        try {
            for (proxy in eligible) {
                bindings += RelayBindingAllocator.allocate(
                    RelayMapping(
                        proxyName = proxy.name,
                        localPort = 0,
                        remoteHost = proxy.server,
                        remotePort = proxy.port,
                    )
                )
            }

            val rewritten = RelayProfileRewriter.rewrite(
                document = document,
                eligible = eligible,
                localPorts = bindings.map { it.mapping.localPort },
            )

            val targetConfig = File(rootDir, CONFIG_FILE_NAME)
            val tempConfig = File(rootDir, "$CONFIG_FILE_NAME.relay")
            tempConfig.writeText(rewritten.yaml, StandardCharsets.UTF_8)
            if (!tempConfig.renameTo(targetConfig)) {
                targetConfig.delete()
                if (!tempConfig.renameTo(targetConfig)) {
                    tempConfig.delete()
                    throw IOException("failed to replace relay config.yaml")
                }
            }

            val clashDns = parseDnsListenAddress(rewritten.dnsListen)
            val resolver = RelayDnsResolver(
                endpointsProvider = {
                    val endpoints = LinkedHashSet<InetSocketAddress>()
                    if (clashDns != null)
                        endpoints += clashDns
                    endpoints += systemDnsProvider()
                    endpoints.toList()
                },
                protector = protector,
            )

            val nextServer = LocalRelayServer(
                bindings = bindings,
                protector = protector,
                resolver = resolver,
                log = log,
            )

            stopServerLocked()
            server = nextServer
            nextServer.start()
            log("relay: started with ${bindings.size} mappings")
            return rootDir
        } catch (e: Exception) {
            bindings.forEach { runCatching { it.close() } }
            throw e
        }
    }

    private fun stopServerLocked() {
        server?.close()
        server = null
    }

    override fun close() = synchronized(lock) {
        stopServerLocked()
        rootDir.deleteRecursively()
        Unit
    }

    companion object {
        private const val CONFIG_FILE_NAME = "config.yaml"
    }
}
