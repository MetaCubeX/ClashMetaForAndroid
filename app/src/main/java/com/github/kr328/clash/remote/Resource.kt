package com.github.kr328.clash.remote

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class Resource<T> {
    private interface Callback<T> {
        fun accept(value: T)
    }

    private val pending: MutableSet<Callback<T>> = mutableSetOf()

    private var value: T? = null

    suspend fun get(): T {
        return suspendCancellableCoroutine { ctx ->
            val callback = object : Callback<T> {
                override fun accept(value: T) {
                    ctx.resume(value)
                }
            }

            ctx.invokeOnCancellation {
                cancel(callback)
            }

            get(callback)
        }
    }

    fun set(v: T?) {
        setAndNotify(v)
    }

    fun reset(v: T) {
        resetIfMatched(v)
    }

    private fun get(callback: Callback<T>) {
        val current = synchronized(this) {
            val v = value
            if (v == null) {
                pending.add(callback)
            }
            v
        }

        if (current != null) {
            callback.accept(current)
        }
    }

    private fun setAndNotify(value: T?) {
        val callbacks = synchronized(this) {
            this.value = value

            if (value != null && pending.isNotEmpty()) {
                pending.toList().also { pending.clear() }
            } else {
                emptyList()
            }
        }

        if (value != null) {
            callbacks.forEach {
                it.accept(value)
            }
        }
    }

    @Synchronized
    private fun resetIfMatched(value: T) {
        if (this.value === value) {
            this.value = null
        }
    }

    @Synchronized
    private fun cancel(callback: Callback<T>) {
        pending.remove(callback)
    }
}