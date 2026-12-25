package com.github.kr328.clash.service

import android.content.Intent
import android.os.Binder
import android.os.IBinder
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.service.clash.clashRuntime
import com.github.kr328.clash.service.clash.module.*
import com.github.kr328.clash.service.keepalive.KeepAliveScheduler
import com.github.kr328.clash.service.keepalive.KeepAliveTrimModule
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.cancelAndJoinBlocking
import com.github.kr328.clash.service.util.sendClashStarted
import com.github.kr328.clash.service.util.sendClashStopped
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

class ClashService : BaseService() {
    private val self: ClashService
        get() = this

    private var reason: String? = null

    private var keepAliveAttached: Boolean = false
    @Volatile
    private var userRequestedStop: Boolean = false
    @Volatile
    private var configFailed: Boolean = false

    private val runtime = clashRuntime {
        val store = ServiceStore(self)

        val close = install(CloseModule(self))
        val config = install(ConfigurationModule(self))
        val network = install(NetworkObserveModule(self))

        if (store.dynamicNotification)
            install(DynamicNotificationModule(self))
        else
            install(StaticNotificationModule(self))

        install(AppListCacheModule(self))
        install(TimeZoneModule(self))
        install(SuspendModule(self))
        install(KeepAliveTrimModule(self))

        try {
            while (isActive) {
                val quit = select<Boolean> {
                    close.onEvent {
                        userRequestedStop = true

                        true
                    }
                    config.onEvent {
                        configFailed = true
                        reason = it.message

                        true
                    }
                    network.onEvent {
                        false
                    }
                }

                if (quit) break
            }
        } catch (e: Exception) {
            Log.e("Create clash runtime: ${e.message}", e)

            configFailed = true
            reason = e.message
        } finally {
            withContext(NonCancellable) {
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        if (StatusProvider.serviceRunning)
            return stopSelf()

        StatusProvider.serviceRunning = true
        StatusProvider.clashServiceRunning = true

        StaticNotificationModule.createNotificationChannel(this)
        StaticNotificationModule.notifyLoadingNotification(this)

        KeepAliveScheduler.onServiceStarted(this)
        keepAliveAttached = true

        runtime.launch()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        sendClashStarted()

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder {
        return Binder()
    }

    override fun onDestroy() {
        val intentionalStop = userRequestedStop || configFailed
        val keepAliveEnabled = ServiceStore(this).keepAlive

        if (intentionalStop || !keepAliveEnabled || !keepAliveAttached) {
            StatusProvider.serviceRunning = false
            StatusProvider.clashServiceRunning = false
        } else {
            // Preserve service_running.lock on unexpected system teardown so keep-alive can recover.
            StatusProvider.clearServiceRunningKeepBootFlag()
        }

        sendClashStopped(reason)

        if (keepAliveAttached) {
            keepAliveAttached = false

            if (intentionalStop) {
                KeepAliveScheduler.onServiceStopped(this)
            } else {
                KeepAliveScheduler.onServiceUnexpectedDestroy(this)
            }
        }

        cancelAndJoinBlocking()

        Log.i("ClashService destroyed: ${reason ?: "successfully"} (intentional=$intentionalStop)")

        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)

        if (keepAliveAttached) {
            KeepAliveScheduler.onTaskRemoved(this)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)

        runtime.requestGc()
    }
}