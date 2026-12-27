package com.github.kr328.clash.design.util

import java.util.Locale

fun formatByteSize(bytes: Long): String {
    val v = bytes.coerceAtLeast(0L)
    return when {
        v >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GiB", v / (1024.0 * 1024.0 * 1024.0))
        v >= 1024L * 1024L -> String.format(Locale.US, "%.2f MiB", v / (1024.0 * 1024.0))
        v >= 1024L -> String.format(Locale.US, "%.1f KiB", v / 1024.0)
        else -> "$v B"
    }
}
