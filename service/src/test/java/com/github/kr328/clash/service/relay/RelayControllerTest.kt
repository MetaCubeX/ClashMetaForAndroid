package com.github.kr328.clash.service.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.DatagramSocket
import java.net.Socket
import java.nio.file.Files

class RelayControllerTest {
    private val protector = object : SocketProtector {
        override fun protect(socket: Socket): Boolean = true

        override fun protect(socket: DatagramSocket): Boolean = true
    }

    @Test
    fun preparesRelayProfileAndCleansItUpOnClose() {
        val source = Files.createTempDirectory("relay-source").toFile()
        val target = Files.createTempDirectory("relay-target").toFile()

        try {
            File(source, "config.yaml").writeText(
                """
                dns:
                  enable: true
                proxies:
                  - name: plain-ss
                    type: ss
                    server: node.example.invalid
                    port: 8388
                    cipher: aes-256-gcm
                    password: fake
                """.trimIndent()
            )

            val controller = RelayController(target, protector)
            val loadDir = controller.prepare(source)

            assertEquals(target, loadDir)
            val rewritten = RelayProfileRewriter.parse(File(loadDir, "config.yaml").readText())
            val proxy = (rewritten["proxies"] as List<*>).single() as Map<*, *>

            assertEquals("127.0.0.1", proxy["server"])
            assertTrue((proxy["port"] as Int) in 1..65535)
            assertEquals("127.0.0.1:1053", (rewritten["dns"] as Map<*, *>)["listen"])

            controller.close()
            assertFalse(target.exists())
        } finally {
            source.deleteRecursively()
            target.deleteRecursively()
        }
    }

    @Test
    fun fallsBackToOriginalProfileOnInvalidYaml() {
        val source = Files.createTempDirectory("relay-bad-source").toFile()
        val target = Files.createTempDirectory("relay-bad-target").toFile()

        try {
            File(source, "config.yaml").writeText("proxies: [")

            val controller = RelayController(target, protector)
            val loadDir = controller.prepare(source)

            assertEquals(source, loadDir)
            assertFalse(target.exists())
            controller.close()
        } finally {
            source.deleteRecursively()
            target.deleteRecursively()
        }
    }
}
