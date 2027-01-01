package com.github.kr328.clash.service.clash.module

import android.app.Service
import android.net.*
import android.os.Build
import android.os.SystemClock
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.asSocketAddressText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

class NetworkObserveModule(service: Service) : Module<Network>(service) {
    private val connectivity = service.getSystemService<ConnectivityManager>()!!
    private val serviceStore = ServiceStore(service)
    private val networks: Channel<Network> = Channel(Channel.UNLIMITED)
    private val resetSignals: Channel<Unit> = Channel(Channel.CONFLATED)
    private val request = NetworkRequest.Builder().apply {
        addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            addCapability(NetworkCapabilities.NET_CAPABILITY_FOREGROUND)
        }
        addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
    }.build()

    private data class NetworkInfo(
        @Volatile var losingMs: Long = 0,
        @Volatile var dnsList: List<InetAddress> = emptyList(),
        @Volatile var capabilities: NetworkCapabilities? = null
    ) {
        fun isAvailable(): Boolean = losingMs < SystemClock.elapsedRealtime()
    }

    private val networkInfos = ConcurrentHashMap<Network, NetworkInfo>()
    private val stateLock = Any()

    private var curBestNetwork: Network? = null
    private var curDnsList = emptyList<String>()
    private var lastEmittedNetwork: Network? = null
    private var offlineSinceElapsedMs: Long = 0L

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            Log.i("NetworkObserve onAvailable network=$network")
            val existing = networkInfos.putIfAbsent(network, NetworkInfo())
            if (existing != null) {
                existing.losingMs = 0
                notifyDnsChange()
            }
        }

        override fun onLosing(network: Network, maxMsToLive: Int) {
            Log.i("NetworkObserve onLosing network=$network")
            networkInfos[network]?.losingMs = SystemClock.elapsedRealtime() + maxMsToLive
            notifyDnsChange()
        }

        override fun onLost(network: Network) {
            Log.i("NetworkObserve onLost network=$network")
            networkInfos.remove(network)
            notifyDnsChange()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val info = networkInfos[network] ?: return
            info.capabilities = networkCapabilities
            notifyDnsChange()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            Log.i("NetworkObserve onLinkPropertiesChanged network=$network $linkProperties")
            networkInfos[network]?.dnsList = linkProperties.dnsServers
            notifyDnsChange()
        }

        override fun onUnavailable() {
            Log.i("NetworkObserve onUnavailable")
        }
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

    private fun networkToInt(entry: Map.Entry<Network, NetworkInfo>): Int {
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
        ) 30 else 0
        return transportScore + unvalidatedPenalty + (if (entry.value.isAvailable()) 0 else 10)
    }

    private fun notifyDnsChange() {
        var nextDns: List<String>? = null
        var shouldReset = false
        synchronized(stateLock) {
            val now = SystemClock.elapsedRealtime()
            val bestWithDns = networkInfos.asSequence()
                .filter { it.value.dnsList.isNotEmpty() }
                .minByOrNull { networkToInt(it) }
            if (bestWithDns == null) {
                curBestNetwork = null
                curDnsList = emptyList()
            } else {
                val dnsList = bestWithDns.value.dnsList.map { it.asSocketAddressText(53) }
                if (dnsList.isNotEmpty() && (curBestNetwork != bestWithDns.key || curDnsList != dnsList)) {
                    Log.i("notifyDnsChange net=$curBestNetwork->${bestWithDns.key} $curDnsList -> $dnsList")
                    curBestNetwork = bestWithDns.key
                    curDnsList = dnsList
                    nextDns = dnsList
                }
            }
            val bestNet = networkInfos.asSequence().minByOrNull { networkToInt(it) }?.key
            if (bestNet == null) {
                if (lastEmittedNetwork != null && offlineSinceElapsedMs == 0L) {
                    offlineSinceElapsedMs = now
                }
            } else {
                val prev = lastEmittedNetwork
                val reconnectedAfterDrop = offlineSinceElapsedMs > 0L && (now - offlineSinceElapsedMs) >= OFFLINE_RESET_MS
                offlineSinceElapsedMs = 0L
                if (bestNet != prev) {
                    lastEmittedNetwork = bestNet
                    networks.trySend(bestNet)
                    if (prev != null) {
                        shouldReset = true
                    }
                } else if (reconnectedAfterDrop) {
                    shouldReset = true
                }
            }
        }
        nextDns?.let { Clash.notifyDnsChanged(it) }
        if (shouldReset && serviceStore.resetConnectionsOnNetworkChange) {
            resetSignals.trySend(Unit)
        }
    }

    override suspend fun run() = coroutineScope {
        register()
        var resetJob: Job? = null
        var lastResetElapsedMs = 0L

        try {
            while (true) {
                val quit = select {
                    networks.onReceive {
                        enqueueEvent(it)

                        false
                    }
                    resetSignals.onReceive {
                        resetJob?.cancel()
                        resetJob = launch(Dispatchers.IO) {
                            delay(RESET_DEBOUNCE_MS)
                            val now = SystemClock.elapsedRealtime()
                            val remaining = RESET_COOLDOWN_MS - (now - lastResetElapsedMs)
                            if (remaining > 0L) {
                                delay(remaining)
                            }
                            if (serviceStore.resetConnectionsOnNetworkChange) {
                                lastResetElapsedMs = SystemClock.elapsedRealtime()
                                Log.i("NetworkObserve reset connections after network switch")
                                Clash.closeConnection("")
                            }
                        }

                        false
                    }
                }
                if (quit) {
                    return@coroutineScope
                }
            }
        } finally {
            resetJob?.cancel()
            withContext(NonCancellable) {
                unregister()

                Log.i("NetworkObserve dns = []")
                Clash.notifyDnsChanged(emptyList())
            }
        }
    }

    private companion object {
        private const val RESET_DEBOUNCE_MS = 300L
        private const val RESET_COOLDOWN_MS = 2000L
        private const val OFFLINE_RESET_MS = 1500L
    }
}