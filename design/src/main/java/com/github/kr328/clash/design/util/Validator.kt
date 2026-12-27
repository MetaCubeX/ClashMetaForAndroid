package com.github.kr328.clash.design.util

import com.github.kr328.clash.common.util.PatternFileName
import java.util.Locale

typealias Validator = (String) -> Boolean

val ValidatorAcceptAll: Validator = {
    true
}

val ValidatorFileName: Validator = {
    PatternFileName.matches(it) && it.isNotBlank()
}

val ValidatorNotBlank: Validator = {
    it.isNotBlank()
}

val ValidatorHttpUrl: Validator = {
    it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
}

val ValidatorAutoUpdateInterval: Validator = {
    it.isEmpty() || (it.toLongOrNull() ?: 0) >= 15
}

val ValidatorAgeSecretKey: Validator = {
    it.isEmpty() || isValidAgeSecretKeys(it)
}

private const val BECH32_CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
private val BECH32_GENERATOR = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)

// Pure-Kotlin equivalent of age.ParseIdentities (X25519 + MLKEM768-X25519 hybrid)
// so live text validation in the UI process never loads libbridge.so/libclash.so.
private fun isValidAgeSecretKeys(input: String): Boolean {
    var count = 0
    for (rawLine in input.split('\n')) {
        val line = rawLine.removeSuffix("\r")
        if (line.isEmpty() || line.startsWith("#")) {
            continue
        }
        val expectedHrp = when {
            line.startsWith("AGE-SECRET-KEY-1") -> "AGE-SECRET-KEY-"
            line.startsWith("AGE-SECRET-KEY-PQ-1") -> "AGE-SECRET-KEY-PQ-"
            else -> return false
        }
        if (!isValidAgeBech32Key(line, expectedHrp, 32)) {
            return false
        }
        count++
    }
    return count > 0
}

private fun isValidAgeBech32Key(s: String, expectedHrp: String, expectedByteLength: Int): Boolean {
    // Age secret keys are strictly uppercase Bech32 (no mixed case).
    if (s.uppercase(Locale.US) != s) return false
    val sep = s.lastIndexOf('1')
    if (sep < 1 || sep + 7 > s.length) return false

    val hrp = s.substring(0, sep)
    if (hrp != expectedHrp) return false

    val dataPart = s.substring(sep + 1).lowercase(Locale.US)
    val data5 = ByteArray(dataPart.length)
    for (i in dataPart.indices) {
        val idx = BECH32_CHARSET.indexOf(dataPart[i])
        if (idx < 0) return false
        data5[i] = idx.toByte()
    }

    if (!verifyBech32Checksum(hrp, data5)) return false

    val payload5Len = data5.size - 6
    var acc = 0
    var bits = 0
    var outBytes = 0
    for (i in 0 until payload5Len) {
        acc = (acc shl 5) or (data5[i].toInt() and 0x1f)
        bits += 5
        while (bits >= 8) {
            bits -= 8
            outBytes++
        }
    }
    if (bits >= 5) return false
    if (bits > 0 && ((acc shl (8 - bits)) and 0xff) != 0) return false
    return outBytes == expectedByteLength
}

private fun verifyBech32Checksum(hrp: String, data5: ByteArray): Boolean {
    val lower = hrp.lowercase(Locale.US)
    var chk = 1
    fun step(v: Int) {
        val top = chk ushr 25
        chk = ((chk and 0x1ffffff) shl 5) xor v
        for (i in 0 until 5) {
            if (((top ushr i) and 1) == 1) {
                chk = chk xor BECH32_GENERATOR[i]
            }
        }
    }
    for (ch in lower) {
        step(ch.code ushr 5)
    }
    step(0)
    for (ch in lower) {
        step(ch.code and 31)
    }
    for (b in data5) {
        step(b.toInt() and 0x1f)
    }
    return chk == 1
}