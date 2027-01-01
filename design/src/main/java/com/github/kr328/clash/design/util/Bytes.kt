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

fun formatByteSpeed(bytesPerSec: Long): String {
    val v = bytesPerSec.coerceAtLeast(0L)
    return when {
        v >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GiB/s", v / (1024.0 * 1024.0 * 1024.0))
        v >= 1024L * 1024L -> String.format(Locale.US, "%.2f MiB/s", v / (1024.0 * 1024.0))
        v >= 1024L -> String.format(Locale.US, "%.1f KiB/s", v / 1024.0)
        else -> "$v B/s"
    }
}

fun formatDurationCompact(durationMs: Long): String {
    val totalSeconds = durationMs.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0L -> String.format(Locale.US, "%dh %02dm", hours, minutes)
        minutes > 0L -> String.format(Locale.US, "%02d:%02d", minutes, seconds)
        else -> String.format(Locale.US, "%02ds", seconds)
    }
}
