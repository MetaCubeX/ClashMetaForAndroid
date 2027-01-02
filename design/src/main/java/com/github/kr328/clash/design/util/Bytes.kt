package com.github.kr328.clash.design.util

import java.util.Locale

fun formatByteSize(bytes: Long): String = bytes.coerceAtLeast(0L).let { v ->
    when {
        v >= 1L shl 30 -> String.format(Locale.US, "%.2f GiB", v / 1073741824.0)
        v >= 1L shl 20 -> String.format(Locale.US, "%.2f MiB", v / 1048576.0)
        v >= 1L shl 10 -> String.format(Locale.US, "%.1f KiB", v / 1024.0)
        else -> "$v B"
    }
}

fun formatByteSpeed(bytesPerSec: Long): String = "${formatByteSize(bytesPerSec)}/s"

fun formatDurationCompact(durationMs: Long): String = (durationMs.coerceAtLeast(0L) / 1000L).let { s ->
    when {
        s >= 3600L -> String.format(Locale.US, "%dh %02dm", s / 3600L, (s % 3600L) / 60L)
        s >= 60L -> String.format(Locale.US, "%02d:%02d", s / 60L, s % 60L)
        else -> String.format(Locale.US, "%02ds", s)
    }
}
