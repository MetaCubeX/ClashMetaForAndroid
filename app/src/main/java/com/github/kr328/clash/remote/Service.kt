package com.github.kr328.clash.remote

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.service.RemoteService
import com.github.kr328.clash.service.remote.IRemoteService
import com.github.kr328.clash.service.remote.unwrap
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume

class Service(private val context: Application, private val crashed: () -> Unit) {
    private var remote: IRemoteService? = null
    private val pending = mutableSetOf<Continuation<IRemoteService>>()

    private val connection = object : ServiceConnection {
        private var lastCrashed: Long = -1

        override fun onServiceConnected(name: ComponentName?, service: IBinder) {
            setRemote(service.unwrap(IRemoteService::class))
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            setRemote(null)

            if (System.currentTimeMillis() - lastCrashed < TOGGLE_CRASHED_INTERVAL) {
                unbind()

                crashed()
            }

            lastCrashed = System.currentTimeMillis()
            Log.w("RemoteService killed or crashed")
        }
    }

    suspend fun awaitRemote(): IRemoteService = suspendCancellableCoroutine { continuation ->
        synchronized(this) {
            val current = remote
            if (current != null) {
                continuation.resume(current)
            } else {
                pending.add(continuation)
                continuation.invokeOnCancellation {
                    synchronized(this) { pending.remove(continuation) }
                }
            }
        }
    }

    @Synchronized
    private fun setRemote(service: IRemoteService?) {
        remote = service
        if (service != null) {
            val waiting = pending.toList()
            pending.clear()
            waiting.forEach { it.resume(service) }
        }
    }

    @Synchronized
    fun resetIfCurrent(service: IRemoteService) {
        if (remote === service) remote = null
    }

    fun bind() {
        try {
            context.bindService(RemoteService::class.intent, connection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            unbind()

            crashed()
        }
    }

    fun unbind() {
        try {
            context.unbindService(connection)
        } catch (_: Exception) {
            // Binding may have failed.
        }
        setRemote(null)
    }

    companion object {
        private val TOGGLE_CRASHED_INTERVAL = TimeUnit.SECONDS.toMillis(10)
    }
}
