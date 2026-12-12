package com.github.kr328.clash.service.store

import android.content.Context
import com.github.kr328.clash.common.store.Store
import com.github.kr328.clash.common.store.asStoreProvider
import com.github.kr328.clash.service.PreferenceProvider
import com.github.kr328.clash.service.model.AccessControlMode
import com.github.kr328.clash.service.model.LandingProxy
import com.github.kr328.clash.service.model.LandingProxyEntry
import com.github.kr328.clash.service.model.LandingProxyType
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.*

class ServiceStore(context: Context) {
    private val store = Store(
        PreferenceProvider
            .createSharedPreferencesFromContext(context)
            .asStoreProvider()
    )

    var activeProfile: UUID? by store.typedString(
        key = "active_profile",
        from = { if (it.isBlank()) null else UUID.fromString(it) },
        to = { it?.toString() ?: "" }
    )

    var bypassPrivateNetwork: Boolean by store.boolean(
        key = "bypass_private_network",
        defaultValue = true
    )

    var bypassChinaNetwork: Boolean by store.boolean(
        key = "bypass_china_network",
        defaultValue = false
    )

    var accessControlMode: AccessControlMode by store.enum(
        key = "access_control_mode",
        defaultValue = AccessControlMode.AcceptAll,
        values = AccessControlMode.values()
    )

    var accessControlPackages by store.stringSet(
        key = "access_control_packages",
        defaultValue = emptySet()
    )

    var dnsHijacking by store.boolean(
        key = "dns_hijacking",
        defaultValue = true
    )

    var systemProxy by store.boolean(
        key = "system_proxy",
        defaultValue = true
    )

    var allowBypass by store.boolean(
        key = "allow_bypass",
        defaultValue = true
    )

    var allowIpv6 by store.boolean(
        key = "allow_ipv6",
        defaultValue = false
    )

    var tunStackMode by store.string(
        key = "tun_stack_mode",
        defaultValue = "mips"
    )

    var dynamicNotification by store.boolean(
        key = "dynamic_notification",
        defaultValue = true
    )

    var killSwitch by store.boolean(
        key = "kill_switch",
        defaultValue = false
    )

    var landingFrontGroup by store.string(
        key = "landing_front_group",
        defaultValue = ""
    )

    private var landingProxiesRaw by store.string(
        key = "landing_proxies",
        defaultValue = ""
    )

    private var landingActiveRaw by store.string(
        key = "landing_active",
        defaultValue = ""
    )

    private var landingMigrated by store.boolean(
        key = "landing_migrated",
        defaultValue = false
    )

    /** Saved landing proxies, in display order. */
    var landingProxies: List<LandingProxyEntry>
        get() {
            migrateLanding()

            val raw = landingProxiesRaw
            if (raw.isBlank())
                return emptyList()

            return try {
                json.decodeFromString(entriesSerializer, raw)
            } catch (e: Exception) {
                emptyList()
            }
        }
        set(value) {
            landingMigrated = true
            landingProxiesRaw = json.encodeToString(entriesSerializer, value)
        }

    /** Id of the landing proxy in use, or null when none is. */
    var landingActive: String?
        get() {
            migrateLanding()

            return landingActiveRaw.ifBlank { null }
        }
        set(value) {
            landingMigrated = true
            landingActiveRaw = value.orEmpty()
        }

    /**
     * The landing proxy in use as JSON for [com.github.kr328.clash.core.Clash.setLandingProxy],
     * or null when none is.
     */
    fun landingProxyJson(): String? {
        val id = landingActive ?: return null
        val entry = landingProxies.find { it.id == id }?.takeIf { it.isComplete } ?: return null

        return json.encodeToString(
            LandingProxy.serializer(),
            entry.toLandingProxy(landingFrontGroup)
        )
    }

    /** Convert the single landing proxy of older versions into a saved entry. */
    private fun migrateLanding() {
        if (landingMigrated)
            return

        val legacy = store

        val server by legacy.string("landing_server", "")

        if (server.isNotBlank()) {
            val enabled by legacy.boolean("landing_enabled", false)
            val type by legacy.enum("landing_type", LandingProxyType.Socks5, LandingProxyType.values())
            val port by legacy.int("landing_port", 0)
            val username by legacy.string("landing_username", "")
            val password by legacy.string("landing_password", "")
            val skipCertVerify by legacy.boolean("landing_skip_cert_verify", false)
            val sni by legacy.string("landing_sni", "")
            val udp by legacy.boolean("landing_udp", true)

            val entry = LandingProxyEntry(
                id = UUID.randomUUID().toString(),
                type = type,
                server = server.trim(),
                port = port,
                username = username,
                password = password,
                skipCertVerify = skipCertVerify,
                sni = sni,
                udp = udp,
            )

            landingProxiesRaw = json.encodeToString(entriesSerializer, listOf(entry))

            if (enabled)
                landingActiveRaw = entry.id
        }

        landingMigrated = true
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val entriesSerializer = ListSerializer(LandingProxyEntry.serializer())
    }
}
