package com.github.kr328.clash.service.keepalive

import android.app.Service
import android.content.Intent
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.service.clash.module.Module
import kotlinx.coroutines.channels.Channel

/**
 * Lightweight SOCKS-mode helper module that triggers a rate-limited Go GC + `FreeOSMemory()`
 * when the screen turns off, reducing idle RSS before standby memory sweeps.
 */
class KeepAliveTrimModule(service: Service) : Module<Unit>(service) {
    override suspend fun run() {
        val screenOff = receiveBroadcast(false, Channel.CONFLATED) {
            addAction(Intent.ACTION_SCREEN_OFF)
        }

        while (true) {
            screenOff.receive()

            if (KeepAliveScheduler.shouldTrimMemoryOnScreenOff(service)) {
                Log.d("KeepAlive: screen off memory trim requested")
                Clash.forceGc()
            }
        }
    }
}
