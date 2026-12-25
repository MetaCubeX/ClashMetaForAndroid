package com.github.kr328.clash.service.keepalive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.github.kr328.clash.common.log.Log

class KeepAliveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return

        when (action) {
            KeepAliveScheduler.ACTION_HEARTBEAT -> {
                Log.d("KeepAlive: received non-wakeup fallback check")
                KeepAliveScheduler.onCheckAlive(context, "fallback_alarm")
            }
            KeepAliveScheduler.ACTION_RECOVERY_RETRY -> {
                Log.d("KeepAlive: received backoff recovery trigger")
                KeepAliveScheduler.onCheckAlive(context, "recovery_retry", allowImmediate = true, ignoreDelay = true)
            }
            KeepAliveScheduler.ACTION_NETWORK_CHECK -> {
                KeepAliveScheduler.onNetworkCallbackEvent(context)
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                Log.d("KeepAlive: received BOOT_COMPLETED")
                KeepAliveScheduler.onCheckAlive(context, "boot", allowImmediate = true, resetBackoff = true)
            }
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Log.d("KeepAlive: received MY_PACKAGE_REPLACED")
                KeepAliveScheduler.onCheckAlive(context, "package_replaced", allowImmediate = true, resetBackoff = true)
            }
            KeepAliveScheduler.ACTION_PREFERENCE_CHANGED -> {
                Log.d("KeepAlive: preference changed")
                KeepAliveScheduler.applyPreference(context)
            }
        }
    }
}
