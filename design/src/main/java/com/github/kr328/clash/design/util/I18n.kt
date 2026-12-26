package com.github.kr328.clash.design.util

import android.content.Context
import com.github.kr328.clash.common.compat.preferredLocale
import com.github.kr328.clash.core.model.Provider
import com.github.kr328.clash.design.R
import com.github.kr328.clash.service.model.Profile
import java.text.SimpleDateFormat
import java.util.*

private const val DATE_DATE_ONLY = "yyyy-MM-dd"
private const val DATE_TIME_ONLY = "HH:mm:ss.SSS"
private const val DATE_ALL = "$DATE_DATE_ONLY $DATE_TIME_ONLY"
private const val DATE_SIMPLE = "yyyy-MM-dd HH:mm:ss"

private class CachedFormatter(private val pattern: String) {
    private val holder = ThreadLocal<Pair<Locale, SimpleDateFormat>>()

    fun format(date: Date, locale: Locale): String {
        val cached = holder.get()
        val formatter = if (cached != null && cached.first == locale) {
            cached.second
        } else {
            SimpleDateFormat(pattern, locale).also {
                holder.set(locale to it)
            }
        }
        return formatter.format(date)
    }
}

private val formatterAll = CachedFormatter(DATE_ALL)
private val formatterDateOnly = CachedFormatter(DATE_DATE_ONLY)
private val formatterTimeOnly = CachedFormatter(DATE_TIME_ONLY)
private val formatterSimple = CachedFormatter(DATE_SIMPLE)

private const val KIB = 1024L
private const val MIB = 1024L * 1024L
private const val GIB = 1024L * 1024L * 1024L
private const val TIB = 1024L * 1024L * 1024L * 1024L
private const val PIB = 1024L * 1024L * 1024L * 1024L * 1024L
private const val EIB = 1024L * 1024L * 1024L * 1024L * 1024L * 1024L

fun Profile.Type.toString(context: Context): String {
    return when (this) {
        Profile.Type.File -> context.getString(R.string.file)
        Profile.Type.Url -> context.getString(R.string.url)
        Profile.Type.External -> context.getString(R.string.external)
    }
}

fun Provider.type(context: Context): String {
    val type = when (type) {
        Provider.Type.Proxy -> context.getString(R.string.proxy)
        Provider.Type.Rule -> context.getString(R.string.rule)
    }

    val vehicle = when (vehicleType) {
        Provider.VehicleType.HTTP -> context.getString(R.string.http)
        Provider.VehicleType.File -> context.getString(R.string.file)
        Provider.VehicleType.Inline -> context.getString(R.string.inline)
        Provider.VehicleType.Compatible -> context.getString(R.string.compatible)
    }

    return context.getString(R.string.format_provider_type, type, vehicle)
}

@JvmOverloads
fun Date.format(
    context: Context,
    includeDate: Boolean = true,
    includeTime: Boolean = true,
): String {
    val locale = context.resources.configuration.preferredLocale

    return when {
        includeDate && includeTime ->
            formatterAll.format(this, locale)
        includeDate ->
            formatterDateOnly.format(this, locale)
        includeTime ->
            formatterTimeOnly.format(this, locale)
        else -> ""
    }
}

private fun formatTwoDecimals(value: Double, suffix: String): String {
    val hundredths = (value * 100.0 + 0.5).toLong()
    val whole = hundredths / 100L
    val frac = (hundredths % 100L).toInt()
    return buildString(16) {
        append(whole)
        append('.')
        if (frac < 10) append('0')
        append(frac)
        append(' ')
        append(suffix)
    }
}

fun Long.toBytesString(): String {
    return when {
        this > EIB -> formatTwoDecimals(this.toDouble() / EIB, "EiB")
        this > PIB -> formatTwoDecimals(this.toDouble() / PIB, "PiB")
        this > TIB -> formatTwoDecimals(this.toDouble() / TIB, "TiB")
        this > GIB -> formatTwoDecimals(this.toDouble() / GIB, "GiB")
        this > MIB -> formatTwoDecimals(this.toDouble() / MIB, "MiB")
        this > KIB -> formatTwoDecimals(this.toDouble() / KIB, "KiB")
        else -> "$this Bytes"
    }
}

fun Double.toProgress(): Int {
    return this.toInt()
}

fun Long.toDateStr(): String {
    return formatterSimple.format(Date(this), Locale.getDefault())
}