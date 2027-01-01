package com.github.kr328.clash.core

import android.net.Uri
import com.github.kr328.clash.core.bridge.*
import com.github.kr328.clash.core.model.*
import com.github.kr328.clash.core.util.parseInetSocketAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.InetSocketAddress

object Clash {
    enum class OverrideSlot {
        Persist, Session
    }

    private val ConfigurationOverrideJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun reset() {
        Bridge.nativeReset()
    }

    fun forceGc() {
        Bridge.nativeForceGc()
    }

    fun suspendCore(suspended: Boolean) {
        Bridge.nativeSuspend(suspended)
    }

    fun queryTunnelState(): TunnelState {
        val json = Bridge.nativeQueryTunnelState()

        return Json.decodeFromString(TunnelState.serializer(), json)
    }

    fun queryTrafficNow(): Traffic {
        return Bridge.nativeQueryTrafficNow()
    }

    fun queryTrafficTotal(): Traffic {
        return Bridge.nativeQueryTrafficTotal()
    }

    fun notifyDnsChanged(dns: List<String>) {
        Bridge.nativeNotifyDnsChanged(dns.toSet().joinToString(separator = ","))
    }

    fun notifyTimeZoneChanged(name: String, offset: Int) {
        Bridge.nativeNotifyTimeZoneChanged(name, offset)
    }

    fun notifyInstalledAppsChanged(uids: List<Pair<Int, String>>) {
        val uidList = uids.joinToString(separator = ",") { "${it.first}:${it.second}" }

        Bridge.nativeNotifyInstalledAppChanged(uidList)
    }

    fun startTun(
        fd: Int,
        stack: String,
        gateway: String,
        portal: String,
        dns: String,
        markSocket: (Int) -> Boolean,
        querySocketUid: (protocol: Int, source: InetSocketAddress, target: InetSocketAddress) -> Int
    ) {
        Bridge.nativeStartTun(fd, stack, gateway, portal, dns, object : TunInterface {
            override fun markSocket(fd: Int) {
                markSocket(fd)
            }

            override fun querySocketUid(protocol: Int, source: String, target: String): Int {
                return querySocketUid(
                    protocol,
                    parseInetSocketAddress(source),
                    parseInetSocketAddress(target)
                )
            }
        })
    }

    fun stopTun() {
        Bridge.nativeStopTun()
    }

    fun startHttp(listenAt: String): String? {
        return Bridge.nativeStartHttp(listenAt)
    }

    fun stopHttp() {
        Bridge.nativeStopHttp()
    }

    fun queryGroupNames(excludeNotSelectable: Boolean): List<String> {
        val names = Json.Default.decodeFromString(
            JsonArray.serializer(),
            Bridge.nativeQueryGroupNames(excludeNotSelectable)
        )

        return names.map {
            require(it.jsonPrimitive.isString)

            it.jsonPrimitive.content
        }
    }

    fun queryGroup(name: String, sort: ProxySort): ProxyGroup {
        return Bridge.nativeQueryGroup(name, sort.name)
            ?.let { Json.Default.decodeFromString(ProxyGroup.serializer(), it) }
            ?: ProxyGroup("Unknown", emptyList(), "")
    }

    fun healthCheck(name: String): CompletableDeferred<Unit> {
        return CompletableDeferred<Unit>().apply {
            Bridge.nativeHealthCheck(this, name)
        }
    }

    fun healthCheckAll() {
        Bridge.nativeHealthCheckAll()
    }

    fun patchSelector(selector: String, name: String): Boolean {
        return Bridge.nativePatchSelector(selector, name)
    }

    fun fetchAndValid(
        path: File,
        url: String,
        force: Boolean,
        reportStatus: (FetchStatus) -> Unit
    ): CompletableDeferred<Unit> {
        return CompletableDeferred<Unit>().apply {
            Bridge.nativeFetchAndValid(
                object : FetchCallback {
                    override fun report(statusJson: String) {
                        reportStatus(
                            Json.Default.decodeFromString(
                                FetchStatus.serializer(),
                                statusJson
                            )
                        )
                    }

                    override fun complete(error: String?) {
                        if (error != null)
                            completeExceptionally(ClashException(error))
                        else
                            complete(Unit)
                    }
                },
                path.absolutePath,
                url,
                force
            )
        }
    }

    fun load(path: File): CompletableDeferred<Unit> {
        return CompletableDeferred<Unit>().apply {
            Bridge.nativeLoad(this, path.absolutePath)
        }
    }

    fun queryProviders(): List<Provider> {
        val providers =
            Json.Default.decodeFromString(JsonArray.serializer(), Bridge.nativeQueryProviders())

        return List(providers.size) {
            Json.Default.decodeFromJsonElement(Provider.serializer(), providers[it])
        }
    }

    fun updateProvider(type: Provider.Type, name: String): CompletableDeferred<Unit> {
        return CompletableDeferred<Unit>().apply {
            Bridge.nativeUpdateProvider(this, type.toString(), name)
        }
    }

    fun queryOverride(slot: OverrideSlot): ConfigurationOverride {
        return try {
            ConfigurationOverrideJson.decodeFromString(
                ConfigurationOverride.serializer(),
                Bridge.nativeReadOverride(slot.ordinal)
            )
        } catch (e: Exception) {
            ConfigurationOverride()
        }
    }

    fun patchOverride(slot: OverrideSlot, configuration: ConfigurationOverride) {
        Bridge.nativeWriteOverride(
            slot.ordinal,
            ConfigurationOverrideJson.encodeToString(
                ConfigurationOverride.serializer(),
                configuration
            )
        )
    }

    fun clearOverride(slot: OverrideSlot) {
        Bridge.nativeClearOverride(slot.ordinal)
    }

    fun queryConfiguration(): UiConfiguration {
        return Json.Default.decodeFromString(
            UiConfiguration.serializer(),
            Bridge.nativeQueryConfiguration()
        )
    }

    @Serializable
    private data class RawConnectionMetadata(
        val network: String = "",
        val type: String = "",
        val host: String = "",
        val destinationIP: String = "",
        val destinationPort: JsonPrimitive? = null,
        val sourceIP: String = "",
        val sourcePort: JsonPrimitive? = null,
        val process: String = "",
    )

    @Serializable
    private data class RawConnectionTracker(
        val id: String = "",
        val metadata: RawConnectionMetadata? = null,
        val upload: Long = 0L,
        val download: Long = 0L,
        val start: String = "",
        val chains: List<String>? = null,
        val rule: String = "",
        val rulePayload: String = "",
    )

    @Serializable
    private data class RawConnectionSnapshot(
        val downloadTotal: Long = 0L,
        val uploadTotal: Long = 0L,
        val memory: Long = 0L,
        val connections: List<RawConnectionTracker?>? = null,
    )

    private fun parseRfc3339ToEpochMillis(value: String): Long {
        if (value.length < 20) return 0L
        if (value[4] != '-' || value[7] != '-' || (value[10] != 'T' && value[10] != 't') ||
            value[13] != ':' || value[16] != ':'
        ) return 0L

        val year = value.substring(0, 4).toIntOrNull() ?: return 0L
        val month = value.substring(5, 7).toIntOrNull() ?: return 0L
        val day = value.substring(8, 10).toIntOrNull() ?: return 0L
        val hour = value.substring(11, 13).toIntOrNull() ?: return 0L
        val minute = value.substring(14, 16).toIntOrNull() ?: return 0L
        val second = value.substring(17, 19).toIntOrNull() ?: return 0L
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..60) {
            return 0L
        }

        var idx = 19
        var millis = 0L
        if (idx < value.length && value[idx] == '.') {
            idx++
            var frac = 0
            var digits = 0
            while (idx < value.length && value[idx] in '0'..'9') {
                if (digits < 3) {
                    frac = frac * 10 + (value[idx] - '0')
                    digits++
                }
                idx++
            }
            while (digits < 3) {
                frac *= 10
                digits++
            }
            millis = frac.toLong()
        }

        var offsetSeconds = 0L
        if (idx < value.length) {
            when (val tz = value[idx]) {
                'Z', 'z' -> idx++
                '+', '-' -> {
                    if (idx + 6 > value.length || value[idx + 3] != ':') return 0L
                    val tzH = value.substring(idx + 1, idx + 3).toIntOrNull() ?: return 0L
                    val tzM = value.substring(idx + 4, idx + 6).toIntOrNull() ?: return 0L
                    val sign = if (tz == '+') 1L else -1L
                    offsetSeconds = sign * (tzH * 3600L + tzM * 60L)
                }
                else -> return 0L
            }
        }

        val y = if (month <= 2) year - 1L else year.toLong()
        val era = if (y >= 0) y / 400L else (y - 399L) / 400L
        val yoe = y - era * 400L
        val m = month.toLong()
        val doy = (153L * (m + if (m > 2) -3L else 9L) + 2L) / 5L + day - 1L
        val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
        val daysSinceEpoch = era * 146097L + doe - 719468L

        val totalSeconds = daysSinceEpoch * 86400L + hour * 3600L + minute * 60L + second - offsetSeconds
        return totalSeconds * 1000L + millis
    }

    @Serializable
    private data class RawMemoryResponse(
        val inuse: Long = 0L,
    )

    @Serializable
    private data class RawRuleExtra(
        val disabled: Boolean = false,
        val hitCount: Long = 0L,
        val missCount: Long = 0L,
    )

    @Serializable
    private data class RawRuleItem(
        val index: Int = 0,
        val type: String = "",
        val payload: String = "",
        val proxy: String = "",
        val size: Int = -1,
        val extra: RawRuleExtra? = null,
    )

    @Serializable
    private data class RawRulesResponse(
        val rules: List<RawRuleItem?>? = null,
    )

    fun callLocalApi(method: String, path: String, body: String? = null): String? {
        return Bridge.nativeCallLocalApi(method, path, body)
    }

    fun queryConnections(): ConnectionSnapshot {
        val memInuse = callLocalApi("GET", "/memory")
            ?.let {
                runCatching {
                    ConfigurationOverrideJson.decodeFromString(RawMemoryResponse.serializer(), it).inuse
                }.getOrDefault(0L)
            }
            ?: 0L
        val payload = callLocalApi("GET", "/connections") ?: return ConnectionSnapshot(memory = memInuse)
        val raw = ConfigurationOverrideJson.decodeFromString(
            RawConnectionSnapshot.serializer(),
            payload
        )
        val items = raw.connections.orEmpty().mapNotNull { info ->
            if (info == null) return@mapNotNull null
            val meta = info.metadata
            ConnectionItem(
                id = info.id,
                network = meta?.network.orEmpty(),
                type = meta?.type.orEmpty(),
                host = meta?.host.orEmpty(),
                destinationIP = meta?.destinationIP.orEmpty(),
                destinationPort = meta?.destinationPort?.contentOrNull?.toIntOrNull() ?: 0,
                sourceIP = meta?.sourceIP.orEmpty(),
                sourcePort = meta?.sourcePort?.contentOrNull?.toIntOrNull() ?: 0,
                process = meta?.process.orEmpty(),
                rule = info.rule,
                rulePayload = info.rulePayload,
                chains = info.chains.orEmpty(),
                upload = info.upload,
                download = info.download,
                start = parseRfc3339ToEpochMillis(info.start),
            )
        }.sortedWith(compareByDescending<ConnectionItem> { it.start }.thenBy { it.id })

        return ConnectionSnapshot(
            downloadTotal = raw.downloadTotal,
            uploadTotal = raw.uploadTotal,
            memory = if (raw.memory > 0L) raw.memory else memInuse,
            connections = items,
        )
    }

    fun closeConnection(id: String = "") {
        val path = if (id.isEmpty()) "/connections" else "/connections/${Uri.encode(id)}"
        callLocalApi("DELETE", path)
    }

    fun queryRules(): List<RuleInfo> {
        val payload = callLocalApi("GET", "/rules") ?: return emptyList()
        val raw = ConfigurationOverrideJson.decodeFromString(
            RawRulesResponse.serializer(),
            payload
        )
        return raw.rules.orEmpty().mapIndexedNotNull { fallbackIndex, item ->
            if (item == null) return@mapIndexedNotNull null
            val extra = item.extra
            RuleInfo(
                index = if (item.index >= 0) item.index else fallbackIndex,
                type = item.type,
                payload = item.payload,
                proxy = item.proxy,
                size = item.size,
                disabled = extra?.disabled ?: false,
                hitCount = extra?.hitCount ?: 0L,
                missCount = extra?.missCount ?: 0L,
            )
        }
    }

    fun setRuleDisabled(index: Int, disabled: Boolean): Boolean {
        if (index < 0) return false
        return callLocalApi("PATCH", "/rules/disable", "{\"$index\":$disabled}") != null
    }

    fun subscribeLogcat(): ReceiveChannel<LogMessage> {
        return Channel<LogMessage>(32).apply {
            Bridge.nativeSubscribeLogcat(object : LogcatInterface {
                override fun received(jsonPayload: String) {
                    trySend(Json.decodeFromString(LogMessage.serializer(), jsonPayload))
                }
            })
        }
    }

    fun setAgeSecretKey(key: String?) {
        Bridge.nativeSetAgeSecretKey(key)
    }

    fun genX25519KeyPair(): AgeKeyPair {
        return parseAgeKeyPair(checkNotNull(Bridge.nativeGenX25519KeyPair()))
    }

    fun genHybridKeyPair(): AgeKeyPair {
        return parseAgeKeyPair(checkNotNull(Bridge.nativeGenHybridKeyPair()))
    }

    fun veritySecretKeys(vararg secretKeys: String): Boolean {
        return Bridge.nativeVeritySecretKeys(secretKeys.firstOrNull() ?: "")
    }

    fun toPublicKeys(vararg secretKeys: String): List<String> {
        return Bridge.nativeToPublicKeys(secretKeys.firstOrNull() ?: "")
            ?.let { Json.Default.decodeFromString(ListSerializer(String.serializer()), it) }
            ?: emptyList()
    }

    fun verityPublicKeys(vararg publicKeys: String): Boolean {
        return Bridge.nativeVerityPublicKeys(publicKeys.firstOrNull() ?: "")
    }

    private fun parseAgeKeyPair(value: String): AgeKeyPair {
        return Json.Default.decodeFromString(AgeKeyPair.serializer(), value)
    }
}