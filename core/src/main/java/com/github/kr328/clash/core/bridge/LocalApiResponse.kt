package com.github.kr328.clash.core.bridge

import androidx.annotation.Keep

@Keep
data class LocalApiResponse @Keep constructor(
    val code: Int,
    val data: String,
    val error: String?,
) {
    val isSuccessful: Boolean
        get() = error == null && code in 200..299
}
