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
import com.github.kr328.clash.util.unbindServiceSilent
import java.util.concurrent.TimeUnit

class Service(private val context: Application, val crashed: () -> Unit) {
    val remote = Resource<IRemoteService>()

    private var bound: Boolean = false

    private val connection = object : ServiceConnection {
        private var lastCrashed: Long = -1

        override fun onServiceConnected(name: ComponentName?, service: IBinder) {
            remote.set(service.unwrap(IRemoteService::class))
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote.set(null)

            val now = System.currentTimeMillis()
            if (lastCrashed >= 0 && now - lastCrashed < TOGGLE_CRASHED_INTERVAL) {
                unbind()

                crashed()
            }

            lastCrashed = now
            Log.w("RemoteService killed or crashed")
        }

        override fun onBindingDied(name: ComponentName?) {
            remote.set(null)

            val wasBound = bound
            unbind()

            val now = System.currentTimeMillis()
            if (lastCrashed >= 0 && now - lastCrashed < TOGGLE_CRASHED_INTERVAL) {
                crashed()
            } else if (wasBound) {
                bind()
            }

            lastCrashed = now
            Log.w("RemoteService binding died")
        }
    }

    fun bind() {
        try {
            bound = context.bindService(RemoteService::class.intent, connection, Context.BIND_AUTO_CREATE)
            if (!bound) {
                unbind()
                crashed()
            }
        } catch (e: Exception) {
            unbind()

            crashed()
        }
    }

    fun unbind() {
        bound = false
        context.unbindServiceSilent(connection)

        remote.set(null)
    }

    companion object {
        private val TOGGLE_CRASHED_INTERVAL = TimeUnit.SECONDS.toMillis(10)
    }
}