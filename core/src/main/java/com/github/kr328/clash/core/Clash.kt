package com.github.kr328.clash.core

import android.net.Uri
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.bridge.*
import com.github.kr328.clash.core.model.*
import com.github.kr328.clash.core.util.parseInetSocketAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.serialization.DeserializationStrategy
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

    fun coreVersion(): String {
        return Bridge.nativeCoreVersion()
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
        val network: String = "", val type: String = "", val host: String = "",
        val destinationIP: String = "", val destinationPort: JsonPrimitive? = null,
        val sourceIP: String = "", val sourcePort: JsonPrimitive? = null, val process: String = "",
    )

    @Serializable
    private data class RawConnectionTracker(
        val id: String = "", val metadata: RawConnectionMetadata? = null,
        val upload: Long = 0L, val download: Long = 0L, val start: String = "",
        val chains: List<String>? = null, val rule: String = "", val rulePayload: String = "",
    )

    @Serializable
    private data class RawConnectionSnapshot(
        val downloadTotal: Long = 0L, val uploadTotal: Long = 0L, val memory: Long = 0L,
        val connections: List<RawConnectionTracker?>? = null,
    )

    @Serializable
    private data class RawMemoryResponse(val inuse: Long = 0L)

    @Serializable
    private data class RawRuleExtra(val disabled: Boolean = false, val hitCount: Long = 0L, val missCount: Long = 0L)

    @Serializable
    private data class RawRuleItem(
        val index: Int = -1, val type: String = "", val payload: String = "",
        val proxy: String = "", val size: Int = -1, val extra: RawRuleExtra? = null,
    )

    @Serializable
    private data class RawRulesResponse(val rules: List<RawRuleItem?>? = null)

    private fun asciiInt(s: String, start: Int, len: Int): Int {
        if (start < 0 || len <= 0 || start + len > s.length) return -1
        var v = 0
        for (i in start until start + len) {
            val d = s[i] - '0'
            if (d !in 0..9) return -1
            v = v * 10 + d
        }
        return v
    }

    internal fun parseRfc3339ToEpochMillis(value: String): Long {
        if (value.length < 20 || value[4] != '-' || value[7] != '-' ||
            (value[10] != 'T' && value[10] != 't') || value[13] != ':' || value[16] != ':'
        ) return 0L
        val y0 = asciiInt(value, 0, 4)
        val mo = asciiInt(value, 5, 2)
        val d = asciiInt(value, 8, 2)
        val h = asciiInt(value, 11, 2)
        val mi = asciiInt(value, 14, 2)
        val s = asciiInt(value, 17, 2)
        val maxDay = when (mo) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if ((y0 % 4 == 0 && y0 % 100 != 0) || y0 % 400 == 0) 29 else 28
            else -> 0
        }
        if (y0 < 0 || mo !in 1..12 || d !in 1..maxDay || h !in 0..23 || mi !in 0..59 || s !in 0..60) return 0L

        var idx = 19
        var millis = 0L
        if (idx < value.length && value[idx] == '.') {
            val start = ++idx
            var frac = 0
            while (idx < value.length && value[idx] in '0'..'9') {
                if (idx - start < 3) frac = frac * 10 + (value[idx] - '0')
                idx++
            }
            val digits = idx - start
            if (digits == 0) return 0L
            millis = frac * when (digits) { 1 -> 100L; 2 -> 10L; else -> 1L }
        }
        if (idx >= value.length) return 0L
        val offsetSec = when (val tz = value[idx]) {
            'Z', 'z' -> if (idx + 1 == value.length) 0L else return 0L
            '+', '-' -> {
                if (idx + 6 != value.length || value[idx + 3] != ':') return 0L
                val tzH = asciiInt(value, idx + 1, 2)
                val tzM = asciiInt(value, idx + 4, 2)
                if (tzH !in 0..23 || tzM !in 0..59) return 0L
                (if (tz == '+') 1L else -1L) * (tzH * 3600L + tzM * 60L)
            }
            else -> return 0L
        }
        val y = if (mo <= 2) y0 - 1L else y0.toLong()
        val era = if (y >= 0) y / 400L else (y - 399L) / 400L
        val yoe = y - era * 400L
        val doy = (153L * (mo + if (mo > 2) -3L else 9L) + 2L) / 5L + d - 1L
        val days = era * 146097L + yoe * 365L + yoe / 4L - yoe / 100L + doy - 719468L
        return (days * 86400L + h * 3600L + mi * 60L + s - offsetSec) * 1000L + millis
    }

    fun callLocalApi(method: String, path: String, body: String? = null): LocalApiResponse =
        Bridge.nativeCallLocalApi(method, path, body)

    internal fun requireLocalApiSuccess(method: String, path: String, response: LocalApiResponse): String {
        if (response.error != null) throw ClashException("Local API $method $path failed: ${response.error}")
        if (response.code !in 200..299) {
            val detail = response.data.trim().take(256)
            val suffix = if (detail.isNotEmpty()) ": $detail" else ""
            throw ClashException("Local API $method $path returned HTTP ${response.code}$suffix")
        }
        return response.data
    }

    internal fun isCloseConnectionResponseAccepted(id: String, response: LocalApiResponse): Boolean =
        response.error == null && (response.code in 200..299 || (id.isNotEmpty() && response.code == 404))

    private fun <T> decodeLocalJson(endpoint: String, serializer: DeserializationStrategy<T>, payload: String): T =
        try {
            ConfigurationOverrideJson.decodeFromString(serializer, payload)
        } catch (e: Exception) {
            throw ClashException("Failed to decode $endpoint response: ${e.message}")
        }

    internal fun decodeConnectionsSnapshot(payload: String, fallbackMemory: Long = 0L): ConnectionSnapshot {
        val raw = decodeLocalJson("/connections", RawConnectionSnapshot.serializer(), payload)
        val items = raw.connections.orEmpty().mapNotNull { info ->
            if (info == null) return@mapNotNull null
            val m = info.metadata
            ConnectionItem(
                id = info.id,
                network = m?.network.orEmpty(),
                type = m?.type.orEmpty(),
                host = m?.host.orEmpty(),
                destinationIP = m?.destinationIP.orEmpty(),
                destinationPort = m?.destinationPort?.contentOrNull?.toIntOrNull() ?: 0,
                sourceIP = m?.sourceIP.orEmpty(),
                sourcePort = m?.sourcePort?.contentOrNull?.toIntOrNull() ?: 0,
                process = m?.process.orEmpty(),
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
            memory = if (raw.memory > 0L) raw.memory else fallbackMemory,
            connections = items,
        )
    }

    fun queryConnections(): ConnectionSnapshot {
        val memResp = callLocalApi("GET", "/memory")
        val memInuse = if (memResp.isSuccessful && memResp.data.isNotBlank()) {
            runCatching {
                ConfigurationOverrideJson.decodeFromString(RawMemoryResponse.serializer(), memResp.data).inuse
            }.onFailure { Log.w("Failed to decode /memory response: ${it.message}") }.getOrDefault(0L)
        } else {
            if (!memResp.isSuccessful) {
                Log.w("Local API GET /memory failed: code=${memResp.code} err=${memResp.error} body=${memResp.data.trim().take(256)}")
            }
            0L
        }
        val payload = requireLocalApiSuccess("GET", "/connections", callLocalApi("GET", "/connections"))
        return decodeConnectionsSnapshot(payload, memInuse)
    }

    fun closeConnection(id: String = ""): Boolean {
        val path = if (id.isEmpty()) "/connections" else "/connections/${Uri.encode(id)}"
        val resp = callLocalApi("DELETE", path)
        if (!isCloseConnectionResponseAccepted(id, resp)) {
            Log.w("Local API DELETE $path failed: code=${resp.code} err=${resp.error} body=${resp.data.trim().take(256)}")
            requireLocalApiSuccess("DELETE", path, resp)
        }
        return true
    }

    internal fun decodeRules(payload: String): List<RuleInfo> {
        val raw = decodeLocalJson("/rules", RawRulesResponse.serializer(), payload)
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

    fun queryRules(): List<RuleInfo> =
        decodeRules(requireLocalApiSuccess("GET", "/rules", callLocalApi("GET", "/rules")))

    fun setRuleDisabled(index: Int, disabled: Boolean): Boolean {
        if (index < 0) throw ClashException("Invalid rule index: $index")
        val resp = callLocalApi("PATCH", "/rules/disable", "{\"$index\":$disabled}")
        if (!resp.isSuccessful) {
            Log.w("Local API PATCH /rules/disable failed: code=${resp.code} err=${resp.error} body=${resp.data.trim().take(256)}")
            requireLocalApiSuccess("PATCH", "/rules/disable", resp)
        }
        return true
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