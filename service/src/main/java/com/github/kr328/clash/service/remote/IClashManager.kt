package com.github.kr328.clash.service.remote

import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.*
import com.github.kr328.kaidl.BinderInterface

@BinderInterface
interface IClashManager {
    fun queryTunnelState(): TunnelState
    fun queryTrafficTotal(): Long
    fun queryProxyGroupNames(excludeNotSelectable: Boolean): List<String>
    fun queryProxyGroup(name: String, proxySort: ProxySort): ProxyGroup
    fun queryConfiguration(): UiConfiguration
    fun queryProviders(): ProviderList

    fun patchSelector(group: String, name: String): Boolean

    suspend fun healthCheck(group: String)
    suspend fun updateProvider(type: Provider.Type, name: String)

    fun queryOverride(slot: Clash.OverrideSlot): ConfigurationOverride
    fun patchOverride(slot: Clash.OverrideSlot, configuration: ConfigurationOverride)
    fun clearOverride(slot: Clash.OverrideSlot)

    fun setLogObserver(observer: ILogObserver?)

    fun queryConnections(): ConnectionSnapshot
    fun closeConnection(id: String): Boolean
    fun closeAllConnections()
    fun queryMemory(): CoreMemoryInfo
    fun forceGc()
    fun queryRules(): RuleList
    fun setRuleDisabled(index: Int, disabled: Boolean): Boolean
    fun flushDnsCache()
    fun flushFakeIpCache(): String?
    suspend fun updateGeoDatabases()
    fun queryDns(name: String, qType: String): DnsQueryResult
    fun unfixProxy(group: String): Boolean

    fun genX25519KeyPair(): AgeKeyPair
    fun genHybridKeyPair(): AgeKeyPair
    fun veritySecretKeys(secretKeys: String): Boolean
    fun toPublicKeys(secretKeys: String): List<String>
    fun verityPublicKeys(publicKeys: String): Boolean
}