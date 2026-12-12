package com.github.kr328.clash.service.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class LandingProxyType(val wireName: String) {
    Http("http"),
    Https("https"),
    Socks5("socks5"),
}

/**
 * Explicit landing (exit) proxy, chained behind [frontGroup]:
 * device -> front group's selected node -> landing proxy -> target.
 *
 * Serialized as the JSON consumed by the core (`native/config/landing.go`).
 */
@Serializable
data class LandingProxy(
    @SerialName("type") val type: String,
    @SerialName("server") val server: String,
    @SerialName("port") val port: Int,
    @SerialName("username") val username: String = "",
    @SerialName("password") val password: String = "",
    @SerialName("frontGroup") val frontGroup: String = "",
    @SerialName("skipCertVerify") val skipCertVerify: Boolean = false,
    @SerialName("sni") val sni: String = "",
    @SerialName("udp") val udp: Boolean = false,
)

/**
 * A saved landing proxy. Any number can be saved; at most one is active
 * (see [com.github.kr328.clash.service.store.ServiceStore.landingActive]).
 */
@Serializable
data class LandingProxyEntry(
    @SerialName("id") val id: String,
    @SerialName("name") val name: String = "",
    @SerialName("type") val type: LandingProxyType = LandingProxyType.Socks5,
    @SerialName("server") val server: String = "",
    @SerialName("port") val port: Int = 0,
    @SerialName("username") val username: String = "",
    @SerialName("password") val password: String = "",
    @SerialName("skipCertVerify") val skipCertVerify: Boolean = false,
    @SerialName("sni") val sni: String = "",
    @SerialName("udp") val udp: Boolean = true,
) {
    val isComplete: Boolean
        get() = server.isNotBlank() && port in 1..65535

    /** [name], or `server:port` when unnamed. */
    val displayName: String
        get() = name.ifBlank { "${server.trim()}:$port" }

    fun toLandingProxy(frontGroup: String): LandingProxy = LandingProxy(
        type = type.wireName,
        server = server.trim(),
        port = port,
        username = username,
        password = password,
        frontGroup = frontGroup,
        skipCertVerify = skipCertVerify,
        sni = sni.trim(),
        udp = udp,
    )
}
