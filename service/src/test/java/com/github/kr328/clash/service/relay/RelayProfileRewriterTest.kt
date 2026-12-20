package com.github.kr328.clash.service.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayProfileRewriterTest {
    @Test
    fun rewritesOnlyPlainProxiesAndKeepsCredentialsAndGroups() {
        val yaml = """
            dns:
              enable: true
            proxies:
              - name: ss-plain
                type: ss
                server: ss.example.com
                port: 8388
                cipher: aes-256-gcm
                password: fake-password
                udp: true
              - name: vmess-ws
                type: vmess
                server: ws.example.com
                port: 443
                uuid: fake-uuid
                network: ws
                tls: true
                ws-opts:
                  path: /ws
              - name: vmess-plain
                type: vmess
                server: vm.example.com
                port: 80
                uuid: fake-uuid-2
                alterId: 0
                tls: false
                network: tcp
              - name: ss-plugin
                type: ss
                server: plugin.example.com
                port: 443
                cipher: aes-256-gcm
                password: fake-password-2
                plugin: obfs
              - name: chained
                type: ss
                server: chain.example.com
                port: 8388
                cipher: aes-256-gcm
                password: fake-password-3
                dialer-proxy: outer
              - name: loopback
                type: ss
                server: 127.0.0.1
                port: 1080
                cipher: aes-256-gcm
                password: fake-password-4
            proxy-groups:
              - name: PROXY
                type: select
                proxies: [ss-plain, vmess-plain]
        """.trimIndent()

        val document = RelayProfileRewriter.parse(yaml)
        val eligible = RelayProfileRewriter.findEligibleProxies(document)

        assertEquals(listOf("ss-plain", "vmess-plain"), eligible.map { it.name })

        val rewritten = RelayProfileRewriter.rewrite(document, eligible, listOf(31000, 31001))
        assertEquals("127.0.0.1:1053", rewritten.dnsListen)
        assertEquals(listOf("ss-plain", "vmess-plain"), rewritten.mappings.map { it.proxyName })

        val loaded = RelayProfileRewriter.parse(rewritten.yaml)
        val proxies = (loaded["proxies"] as List<*>).map { it as Map<*, *> }

        assertEquals("127.0.0.1", proxies[0]["server"])
        assertEquals(31000, proxies[0]["port"])
        assertEquals("fake-password", proxies[0]["password"])
        assertTrue(proxies[0]["udp"] == true)

        assertEquals("ws.example.com", proxies[1]["server"])
        assertEquals(443, proxies[1]["port"])

        assertEquals("127.0.0.1", proxies[2]["server"])
        assertEquals(31001, proxies[2]["port"])
        assertEquals("fake-uuid-2", proxies[2]["uuid"])

        assertEquals("plugin.example.com", proxies[3]["server"])
        assertEquals("chain.example.com", proxies[4]["server"])
        assertEquals("127.0.0.1", proxies[5]["server"])
        assertEquals(1080, proxies[5]["port"])

        val groups = loaded["proxy-groups"] as List<*>
        val group = groups.single() as Map<*, *>
        assertEquals(listOf("ss-plain", "vmess-plain"), group["proxies"])
        assertEquals("127.0.0.1:1053", (loaded["dns"] as Map<*, *>)["listen"])
    }

    @Test
    fun parsesWhenSurrogatePairCrossesSnakeYamlBufferBoundary() {
        val prefix = "proxies:\n  - name: p\n    type: ss\n    server: example.com\n    port: 1\n    note: "
        val yaml = prefix + "x".repeat(1023 - prefix.length) + "\uD83C\uDDFD\n"

        assertTrue(Character.isHighSurrogate(yaml[1023]))
        val parsed = RelayProfileRewriter.parse(yaml)
        assertEquals(1, (parsed["proxies"] as List<*>).size)
    }

    @Test
    fun respectsExistingDnsListenAndDisabledDns() {
        val enabledYaml = """
            dns:
              enable: true
              listen: 0.0.0.0:5353
            proxies:
              - name: ss
                type: ss
                server: example.com
                port: 8388
                cipher: aes-256-gcm
                password: fake
        """.trimIndent()
        val enabled = RelayProfileRewriter.parse(enabledYaml)
        val eligible = RelayProfileRewriter.findEligibleProxies(enabled)
        val rewritten = RelayProfileRewriter.rewrite(enabled, eligible, listOf(31100))

        assertEquals("0.0.0.0:5353", rewritten.dnsListen)
        assertEquals(5353, parseDnsListenAddress(rewritten.dnsListen)?.port)

        val disabledYaml = """
            dns:
              enable: false
            proxies:
              - name: ss
                type: ss
                server: example.com
                port: 8388
                cipher: aes-256-gcm
                password: fake
        """.trimIndent()
        val disabled = RelayProfileRewriter.parse(disabledYaml)
        val disabledEligible = RelayProfileRewriter.findEligibleProxies(disabled)
        val disabledResult = RelayProfileRewriter.rewrite(disabled, disabledEligible, listOf(31101))

        assertNull(disabledResult.dnsListen)
        val disabledLoaded = RelayProfileRewriter.parse(disabledResult.yaml)
        assertNull((disabledLoaded["dns"] as Map<*, *>)["listen"])
    }
}
