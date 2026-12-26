package com.github.kr328.clash.core.util

import com.github.kr328.clash.core.model.Traffic

fun Traffic.trafficUpload(): String {
    return trafficString(scaleTraffic(this ushr 32))
}

fun Traffic.trafficDownload(): String {
    return trafficString(scaleTraffic(this and 0xFFFFFFFF))
}

fun Traffic.trafficTotal(): String {
    val upload = scaleTraffic(this ushr 32)
    val download = scaleTraffic(this and 0xFFFFFFFF)

    return trafficString(upload + download)
}

private fun formatHundredths(hundredths: Long, unit: String): String {
    val whole = hundredths / 100L
    val frac = (hundredths % 100L).toInt()
    return buildString(16) {
        append(whole)
        append('.')
        if (frac < 10) append('0')
        append(frac)
        append(' ')
        append(unit)
    }
}

private fun trafficString(scaled: Long): String {
    return when {
        scaled > 1024 * 1024 * 1024 * 100L -> {
            formatHundredths(scaled / (1024L * 1024L * 1024L), "GiB")
        }
        scaled > 1024 * 1024 * 100L -> {
            formatHundredths(scaled / (1024L * 1024L), "MiB")
        }
        scaled > 1024 * 100L -> {
            formatHundredths(scaled / 1024L, "KiB")
        }
        else -> {
            "$scaled Bytes"
        }
    }
}

private fun scaleTraffic(value: Long): Long {
    val type = (value ushr 30) and 0x3
    val data = value and 0x3FFFFFFF

    return when (type) {
        0L -> data
        1L -> data * 1024
        2L -> data * 1024 * 1024
        3L -> data * 1024 * 1024 * 1024
        else -> throw IllegalArgumentException("invalid value type")
    }
}