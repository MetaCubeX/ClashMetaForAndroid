package com.github.kr328.clash.service.clash.module

import android.app.Service
import android.net.*
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.service.util.asSocketAddressText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

class NetworkObserveModule(service: Service) : Module<Network?>(service) {
    private val connectivity = service.getSystemService<ConnectivityManager>()!!
    private val networks: Channel<Network?> = Channel(Channel.UNLIMITED)
    private val handoffSignals: Channel<HandoffSignal> = Channel(Channel.CONFLATED)
    private val coreNotifications: Channel<CoreNotification> = Channel(Channel.UNLIMITED)
    private val request = NetworkRequest.Builder().apply {
        addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            addCapability(NetworkCapabilities.NET_CAPABILITY_FOREGROUND)
        }
        addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
    }.build()

    private data class NetworkIdentity(
        val network: Network,
        val interfaceName: String?,
        val ipv4: Set<String>,
        val ipv6: Set<String>,
    ) {
        fun hasRoutableAddress(): Boolean = ipv4.isNotEmpty() || ipv6.isNotEmpty()
    }

    private enum class HandoffReason(val logName: String) {
        NONE("none"),
        INTERFACE_CHANGE("handoff"),
        OFFLINE_RECOVERY("offline"),
        WAN_RECOVERY("wan_recovery"),
    }

    private sealed class HandoffSignal {
        data class ScheduleHard(val generation: Long) : HandoffSignal()
        object CancelHard : HandoffSignal()
        object SoftRefresh : HandoffSignal()
    }

    private sealed class CoreNotification {
        data class DnsChanged(val dnsList: List<String>) : CoreNotification()
        data class NetworkChanged(val resetConnections: Boolean, val minAgeMs: Long) : CoreNotification()
    }

    private data class NetworkInfo(
        @Volatile var losingElapsedMs: Long = 0L,
        @Volatile var dnsList: List<InetAddress> = emptyList(),
        @Volatile var capabilities: NetworkCapabilities? = null,
        @Volatile var identity: NetworkIdentity? = null,
    ) {
        fun isAvailable(nowElapsedMs: Long): Boolean = losingElapsedMs <= nowElapsedMs
    }

    private val networkInfos = ConcurrentHashMap<Network, NetworkInfo>()
    private val stateLock = Any()

    private var startedElapsedMs: Long = 0L
    private var curBestNetwork: Network? = null
    private var curDnsList = emptyList<String>()
    private var lastEmittedNetwork: Network? = null
    private var hasEmittedNetwork: Boolean = false

    private var lastStableIdentity: NetworkIdentity? = null
    private var lastStableValidated: Boolean = false
    private var offlineSinceElapsedMs: Long = 0L
    private var unvalidatedSinceElapsedMs: Long = 0L
    private var pendingGeneration: Long = 0L
    private var pendingTargetIdentity: NetworkIdentity? = null
    private var pendingHandoffSinceElapsedMs: Long = 0L
    private var pendingHandoffReason: HandoffReason = HandoffReason.NONE
    private var pendingWanDropElapsedMs: Long = 0L
    private var pendingCooldownSoftRefreshedGen: Long = 0L
    private var lastHardResetElapsedMs: Long = 0L

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            Log.i("NetworkObserve onAvailable network=$network")
            val existing = networkInfos.putIfAbsent(network, NetworkInfo())
            if (existing != null) {
                existing.losingElapsedMs = 0L
                updateNetworkState()
            }
        }

        override fun onLosing(network: Network, maxMsToLive: Int) {
            Log.i("NetworkObserve onLosing network=$network")
            networkInfos[network]?.losingElapsedMs =
                SystemClock.elapsedRealtime() + maxMsToLive.coerceAtLeast(0)
            updateNetworkState()
        }

        override fun onLost(network: Network) {
            Log.i("NetworkObserve onLost network=$network")
            networkInfos.remove(network)
            updateNetworkState()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            val info = networkInfos[network] ?: return
            info.capabilities = networkCapabilities
            updateNetworkState()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            Log.i("NetworkObserve onLinkPropertiesChanged network=$network $linkProperties")
            val info = networkInfos[network] ?: return
            info.dnsList = linkProperties.dnsServers
            info.identity = extractIdentity(network, linkProperties)
            updateNetworkState()
        }

        override fun onUnavailable() {
            Log.i("NetworkObserve onUnavailable")
        }
    }

    private fun extractIdentity(network: Network, linkProperties: LinkProperties): NetworkIdentity {
        val ipv4 = HashSet<String>(2)
        val ipv6 = HashSet<String>(4)
        for (linkAddr in linkProperties.linkAddresses) {
            val addr = linkAddr.address
            if (addr.isLinkLocalAddress || addr.isLoopbackAddress || addr.isAnyLocalAddress) {
                continue
            }
            val host = addr.hostAddress ?: continue
            when (addr) {
                is Inet4Address -> ipv4.add(host)
                is Inet6Address -> ipv6.add(host)
            }
        }
        return NetworkIdentity(
            network = network,
            interfaceName = linkProperties.interfaceName,
            ipv4 = ipv4,
            ipv6 = ipv6,
        )
    }

    private fun setsOverlap(a: Set<String>, b: Set<String>): Boolean {
        for (item in a) {
            if (item in b) {
                return true
            }
        }
        return false
    }

    private fun isBreakingChange(prev: NetworkIdentity, cur: NetworkIdentity): Boolean {
        if (prev.interfaceName != null &&
            cur.interfaceName != null &&
            prev.interfaceName != cur.interfaceName
        ) {
            return true
        }

        if (prev.ipv4.isNotEmpty() && cur.ipv4.isNotEmpty()) {
            return !setsOverlap(prev.ipv4, cur.ipv4)
        }
        if (prev.ipv4.isNotEmpty() && cur.ipv4.isEmpty()) {
            return true
        }
        if (prev.ipv4.isEmpty() && cur.ipv4.isNotEmpty()) {
            return prev.network != cur.network && !setsOverlap(prev.ipv6, cur.ipv6)
        }
        if (prev.ipv6.isNotEmpty() && cur.ipv6.isNotEmpty()) {
            return !setsOverlap(prev.ipv6, cur.ipv6)
        }
        if (prev.ipv6.isNotEmpty() && cur.ipv6.isEmpty()) {
            return true
        }
        return false
    }

    private fun isNetworkValidated(entry: Map.Entry<Network, NetworkInfo>): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true
        }
        val caps = entry.value.capabilities ?: return null
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun register(): Boolean {
        Log.i("NetworkObserve start register")
        return try {
            connectivity.registerNetworkCallback(request, callback)

            true
        } catch (e: Exception) {
            Log.w("NetworkObserve register failed", e)

            false
        }
    }

    private fun unregister(): Boolean {
        Log.i("NetworkObserve start unregister")
        try {
            connectivity.unregisterNetworkCallback(callback)
        } catch (e: Exception) {
            Log.w("NetworkObserve unregister failed", e)
        }

        return false
    }

    private fun networkToInt(entry: Map.Entry<Network, NetworkInfo>, nowElapsedMs: Long): Int {
        val capabilities = entry.value.capabilities ?: connectivity.getNetworkCapabilities(entry.key)
        // calculate priority based on transport type, validated state, available state
        // lower value means higher priority
        // wifi > ethernet > usb tethering > bluetooth tethering > cellular > satellite > other
        val transportScore = when {
            capabilities == null -> 100
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> 90
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 0
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 1
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_USB) -> 2
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> 3
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 4
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE) -> 5
            // TRANSPORT_LOWPAN / TRANSPORT_THREAD / TRANSPORT_WIFI_AWARE are not for general internet access, which will not set as default route.
            else -> 20
        }
        val unvalidatedPenalty = if (
            capabilities != null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        ) {
            30
        } else {
            0
        }
        val losingPenalty = if (entry.value.isAvailable(nowElapsedMs)) 0 else 10
        return transportScore + unvalidatedPenalty + losingPenalty
    }

    private fun bestNetwork(nowElapsedMs: Long): Network? {
        return networkInfos.asSequence().minByOrNull { networkToInt(it, nowElapsedMs) }?.key
    }

    private fun updateNetworkState() {
        synchronized(stateLock) {
            val now = SystemClock.elapsedRealtime()

            val bestWithDns = networkInfos.asSequence()
                .filter { it.value.dnsList.isNotEmpty() }
                .minByOrNull { networkToInt(it, now) }

            if (bestWithDns == null) {
                curBestNetwork = null
                curDnsList = emptyList()
            } else {
                val dnsList = bestWithDns.value.dnsList.map { it.asSocketAddressText(53) }
                val prevNet = curBestNetwork
                val prevDnsList = curDnsList
                if (dnsList.isNotEmpty() && (prevNet != bestWithDns.key || prevDnsList != dnsList)) {
                    Log.i("notifyDnsChange net=$prevNet->${bestWithDns.key} $prevDnsList -> $dnsList")
                    curBestNetwork = bestWithDns.key
                    curDnsList = dnsList
                    coreNotifications.trySend(CoreNotification.DnsChanged(dnsList))
                }
            }

            evaluateHandoffLocked(now)

            val bestNet = bestNetwork(now)
            if (!hasEmittedNetwork || lastEmittedNetwork != bestNet) {
                hasEmittedNetwork = true
                lastEmittedNetwork = bestNet
                networks.trySend(bestNet)
            }
        }
    }

    private fun clearPendingHandoffLocked() {
        pendingGeneration++
        pendingTargetIdentity = null
        pendingHandoffSinceElapsedMs = 0L
        pendingHandoffReason = HandoffReason.NONE
        pendingWanDropElapsedMs = 0L
        pendingCooldownSoftRefreshedGen = 0L
    }

    private fun schedulePendingHandoffLocked(
        target: NetworkIdentity,
        now: Long,
        reason: HandoffReason,
        wanDropElapsedMs: Long = 0L,
    ) {
        val gen = ++pendingGeneration
        pendingTargetIdentity = target
        pendingHandoffSinceElapsedMs = now
        pendingHandoffReason = reason
        pendingWanDropElapsedMs = wanDropElapsedMs
        pendingCooldownSoftRefreshedGen = 0L
        handoffSignals.trySend(HandoffSignal.ScheduleHard(gen))
    }

    private fun evaluateHandoffLocked(now: Long) {
        val bestWithIdentity = networkInfos.asSequence()
            .filter { it.value.identity?.hasRoutableAddress() == true }
            .minByOrNull { networkToInt(it, now) }

        if (bestWithIdentity == null) {
            if (lastStableIdentity != null && offlineSinceElapsedMs == 0L) {
                offlineSinceElapsedMs = now
            }
            if (pendingTargetIdentity != null) {
                if (pendingHandoffReason == HandoffReason.WAN_RECOVERY &&
                    pendingWanDropElapsedMs > 0L &&
                    unvalidatedSinceElapsedMs == 0L
                ) {
                    unvalidatedSinceElapsedMs = pendingWanDropElapsedMs
                }
                clearPendingHandoffLocked()
                handoffSignals.trySend(HandoffSignal.CancelHard)
            }
            return
        }

        val cur = bestWithIdentity.value.identity!!
        val validated = isNetworkValidated(bestWithIdentity)
        val wasOfflineSince = offlineSinceElapsedMs
        offlineSinceElapsedMs = 0L
        val offlineDurationMs = if (wasOfflineSince > 0L) {
            (now - wasOfflineSince).coerceAtLeast(0L)
        } else {
            0L
        }

        val prevStable = lastStableIdentity
        if (prevStable == null || now - startedElapsedMs < STARTUP_SETTLE_MS) {
            lastStableIdentity = cur
            if (validated != null) {
                lastStableValidated = validated
            }
            unvalidatedSinceElapsedMs = 0L
            return
        }

        if (offlineDurationMs >= OFFLINE_RECOVERY_MIN_MS) {
            unvalidatedSinceElapsedMs = 0L
            schedulePendingHandoffLocked(cur, now, HandoffReason.OFFLINE_RECOVERY)
            return
        }

        if (isBreakingChange(prevStable, cur)) {
            val existingPending = pendingTargetIdentity
            if (existingPending != null && !isBreakingChange(existingPending, cur)) {
                pendingTargetIdentity = cur
            } else {
                if (pendingHandoffReason == HandoffReason.WAN_RECOVERY &&
                    pendingWanDropElapsedMs > 0L &&
                    unvalidatedSinceElapsedMs == 0L
                ) {
                    unvalidatedSinceElapsedMs = pendingWanDropElapsedMs
                }
                schedulePendingHandoffLocked(cur, now, HandoffReason.INTERFACE_CHANGE)
            }
            return
        }

        // Current network matches lastStableIdentity (same interface + overlapping routable IP).
        if (validated == false) {
            if (lastStableValidated && unvalidatedSinceElapsedMs == 0L) {
                unvalidatedSinceElapsedMs = now
            }
            if (pendingTargetIdentity != null) {
                when (pendingHandoffReason) {
                    HandoffReason.OFFLINE_RECOVERY -> {
                        pendingTargetIdentity = cur
                    }
                    HandoffReason.WAN_RECOVERY -> {
                        // Validation flapped back to false before debounce elapsed; restore drop timestamp and cancel.
                        if (pendingWanDropElapsedMs > 0L) {
                            unvalidatedSinceElapsedMs = pendingWanDropElapsedMs
                        }
                        clearPendingHandoffLocked()
                        lastStableIdentity = cur
                        handoffSignals.trySend(HandoffSignal.CancelHard)
                    }
                    HandoffReason.INTERFACE_CHANGE, HandoffReason.NONE -> {
                        clearPendingHandoffLocked()
                        lastStableIdentity = cur
                        handoffSignals.trySend(HandoffSignal.CancelHard)
                    }
                }
                return
            }
            lastStableIdentity = cur
            if (wasOfflineSince > 0L) {
                handoffSignals.trySend(HandoffSignal.SoftRefresh)
            }
            return
        }

        if (validated == true) {
            val wasUnvalidatedSince = unvalidatedSinceElapsedMs
            unvalidatedSinceElapsedMs = 0L
            lastStableValidated = true
            val unvalidatedDurationMs = if (wasUnvalidatedSince > 0L) {
                (now - wasUnvalidatedSince).coerceAtLeast(0L)
            } else {
                0L
            }
            if (unvalidatedDurationMs >= UNVALIDATED_RECOVERY_MIN_MS) {
                if (pendingTargetIdentity != null && pendingHandoffReason == HandoffReason.OFFLINE_RECOVERY) {
                    pendingTargetIdentity = cur
                } else {
                    schedulePendingHandoffLocked(
                        target = cur,
                        now = now,
                        reason = HandoffReason.WAN_RECOVERY,
                        wanDropElapsedMs = wasUnvalidatedSince,
                    )
                }
                return
            }
        }

        if (pendingTargetIdentity != null) {
            if (pendingHandoffReason == HandoffReason.OFFLINE_RECOVERY ||
                pendingHandoffReason == HandoffReason.WAN_RECOVERY
            ) {
                pendingTargetIdentity = cur
            } else {
                // Bounced back to the original interface/IP before debounce/cooldown expired -> cancel.
                clearPendingHandoffLocked()
                lastStableIdentity = cur
                handoffSignals.trySend(HandoffSignal.CancelHard)
            }
            return
        }

        lastStableIdentity = cur
        if (wasOfflineSince > 0L) {
            handoffSignals.trySend(HandoffSignal.SoftRefresh)
        }
    }

    /**
     * Attempts to commit the pending hard handoff for [expectedGeneration].
     * Returns a positive delay in milliseconds if the reset must be deferred until
     * [HARD_RESET_COOLDOWN_MS] elapses (preserving pending state so the handoff is
     * never dropped and remains cancellable on bounce-back), or `0L` when completed/stale.
     */
    private fun tryExecutePendingHandoff(expectedGeneration: Long): Long {
        synchronized(stateLock) {
            if (pendingGeneration != expectedGeneration) {
                return 0L
            }
            val target = pendingTargetIdentity ?: return 0L
            val since = pendingHandoffSinceElapsedMs
            val reason = pendingHandoffReason

            if (networkInfos.isEmpty()) {
                clearPendingHandoffLocked()
                return 0L
            }

            val now = SystemClock.elapsedRealtime()
            val elapsed = (now - lastHardResetElapsedMs).coerceAtLeast(0L)
            if (lastHardResetElapsedMs > 0L && elapsed < HARD_RESET_COOLDOWN_MS) {
                val remainingMs = (HARD_RESET_COOLDOWN_MS - elapsed).coerceAtLeast(1L)
                if (pendingCooldownSoftRefreshedGen != expectedGeneration) {
                    pendingCooldownSoftRefreshedGen = expectedGeneration
                    Log.i(
                        "NetworkObserve handoff cooldown -> deferring hard reset by ${remainingMs}ms " +
                            "(soft refresh now) net=${target.network} iface=${target.interfaceName} " +
                            "reason=${reason.logName}"
                    )
                    coreNotifications.trySend(
                        CoreNotification.NetworkChanged(resetConnections = false, minAgeMs = 0L)
                    )
                }
                return remainingMs
            }

            pendingTargetIdentity = null
            pendingHandoffSinceElapsedMs = 0L
            pendingHandoffReason = HandoffReason.NONE
            pendingWanDropElapsedMs = 0L
            pendingCooldownSoftRefreshedGen = 0L

            val prev = lastStableIdentity
            lastStableIdentity = target
            val targetCaps = networkInfos[target.network]?.capabilities
            lastStableValidated = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                true
            } else {
                targetCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            }
            unvalidatedSinceElapsedMs = 0L

            lastHardResetElapsedMs = now
            val minAgeMs = (now - since).coerceAtLeast(0L)
            Log.i(
                "NetworkObserve hard handoff net=${prev?.network}->${target.network} " +
                    "iface=${prev?.interfaceName}->${target.interfaceName} " +
                    "reason=${reason.logName} minAgeMs=$minAgeMs"
            )
            coreNotifications.trySend(
                CoreNotification.NetworkChanged(resetConnections = true, minAgeMs = minAgeMs)
            )
            return 0L
        }
    }

    override suspend fun run(): Unit = coroutineScope {
        synchronized(stateLock) {
            startedElapsedMs = SystemClock.elapsedRealtime()
        }

        // Single ordered JNI worker: keeps ConnectivityManager callbacks off stateLock
        // while guaranteeing notifyDnsChanged always completes before notifyNetworkChanged.
        val coreNotifyJob = launch(Dispatchers.IO) {
            for (event in coreNotifications) {
                when (event) {
                    is CoreNotification.DnsChanged -> {
                        Clash.notifyDnsChanged(event.dnsList)
                    }
                    is CoreNotification.NetworkChanged -> {
                        Clash.notifyNetworkChanged(
                            resetConnections = event.resetConnections,
                            minAgeMs = event.minAgeMs
                        )
                    }
                }
            }
        }

        val powerManager = service.getSystemService<PowerManager>()
        val dozeChanged = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            receiveBroadcast(false, Channel.CONFLATED) {
                addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            }
        } else {
            null
        }
        var wasDeviceIdle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            powerManager?.isDeviceIdleMode ?: false
        } else {
            false
        }

        register()

        var pendingHandoffJob: Job? = null

        try {
            while (true) {
                select<Unit> {
                    networks.onReceive {
                        enqueueEvent(it)
                    }
                    handoffSignals.onReceive { signal ->
                        when (signal) {
                            is HandoffSignal.CancelHard -> {
                                pendingHandoffJob?.cancel()
                                pendingHandoffJob = null
                            }
                            is HandoffSignal.SoftRefresh -> {
                                pendingHandoffJob?.cancel()
                                pendingHandoffJob = null
                                Log.i("NetworkObserve brief roam -> soft refresh")
                                coreNotifications.trySend(
                                    CoreNotification.NetworkChanged(resetConnections = false, minAgeMs = 0L)
                                )
                            }
                            is HandoffSignal.ScheduleHard -> {
                                pendingHandoffJob?.cancel()
                                pendingHandoffJob = launch {
                                    delay(HARD_HANDOFF_DEBOUNCE_MS)
                                    while (true) {
                                        val deferMs = tryExecutePendingHandoff(signal.generation)
                                        if (deferMs <= 0L) break
                                        delay(deferMs)
                                    }
                                }
                            }
                        }
                    }
                    if (dozeChanged != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        dozeChanged.onReceive {
                            val isIdle = powerManager?.isDeviceIdleMode ?: false
                            if (wasDeviceIdle && !isIdle) {
                                Log.i("NetworkObserve exited Doze -> soft refresh")
                                coreNotifications.trySend(
                                    CoreNotification.NetworkChanged(resetConnections = false, minAgeMs = 0L)
                                )
                            }
                            wasDeviceIdle = isIdle
                        }
                    }
                }
            }
        } finally {
            pendingHandoffJob?.cancel()
            withContext(NonCancellable) {
                unregister()

                synchronized(stateLock) {
                    curBestNetwork = null
                    curDnsList = emptyList()
                    lastStableIdentity = null
                    lastStableValidated = false
                    offlineSinceElapsedMs = 0L
                    unvalidatedSinceElapsedMs = 0L
                    clearPendingHandoffLocked()
                }

                coreNotifications.close()
                coreNotifyJob.cancelAndJoin()
                Log.i("NetworkObserve dns = []")
                Clash.notifyDnsChanged(emptyList())
            }
        }
    }

    companion object {
        private const val STARTUP_SETTLE_MS = 1_500L
        private const val OFFLINE_RECOVERY_MIN_MS = 1_500L
        private const val UNVALIDATED_RECOVERY_MIN_MS = 5_000L
        private const val HARD_HANDOFF_DEBOUNCE_MS = 400L
        private const val HARD_RESET_COOLDOWN_MS = 2_000L
    }
}