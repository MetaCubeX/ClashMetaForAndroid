package com.github.kr328.clash.core.util

import android.net.InetAddresses
import android.os.Build
import java.net.InetAddress
import java.net.InetSocketAddress

fun parseInetSocketAddress(address: String): InetSocketAddress {
    val trimmed = address.trim()
    val host: String
    val portStr: String

    if (trimmed.startsWith('[')) {
        val closeBracket = trimmed.indexOf(']')
        if (closeBracket < 0 || closeBracket + 1 >= trimmed.length || trimmed[closeBracket + 1] != ':') {
            throw IllegalArgumentException("Invalid socket address: $address")
        }
        host = trimmed.substring(1, closeBracket).substringBefore('%')
        portStr = trimmed.substring(closeBracket + 2)
    } else {
        val colon = trimmed.lastIndexOf(':')
        if (colon <= 0 || colon != trimmed.indexOf(':')) {
            throw IllegalArgumentException("Invalid socket address: $address")
        }
        host = trimmed.substring(0, colon)
        portStr = trimmed.substring(colon + 1)
    }

    val port = portStr.toIntOrNull()
        ?.takeIf { it in 0..65535 }
        ?: throw IllegalArgumentException("Invalid port in socket address: $address")

    val inetAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        InetAddresses.parseNumericAddress(host)
    } else {
        if (host.isEmpty() || !host.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == '.' || it == ':' }) {
            throw IllegalArgumentException("Non-numeric host in socket address: $address")
        }
        InetAddress.getByName(host)
    }

    return InetSocketAddress(inetAddress, port)
}