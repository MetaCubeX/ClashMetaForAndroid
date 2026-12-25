package com.github.kr328.clash.service.keepalive

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.github.kr328.clash.common.log.Log
import java.lang.ref.WeakReference

/**
 * Optional system-bound keep-alive anchor for SOCKS mode (active only when keep-alive is enabled
 * and the user explicitly grants Notification Access).
 *
 * This service never reads, stores, or forwards any notification content. On Android 12+ it calls
 * `migrateNotificationFilter(0, emptyList())` to suppress notification delivery completely.
 *
 * Binding `:background` from `system_server` (`NotificationManagerService`) provides:
 * 1. Higher process-protection weight under aggressive OEM memory killers (e.g. ColorOS Athena);
 * 2. `PROC_STATE_PERSISTENT` exemption for background foreground-service restarts on Android 12+;
 * 3. Automatic system rebinding and immediate `ClashService` recovery after an abnormal process kill,
 *    without using periodic wakeup alarms or persistent wake locks.
 */
class KeepAliveNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()

        connectedRef = WeakReference(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                migrateNotificationFilter(0, emptyList())
            }.onFailure {
                Log.w("KeepAlive: unable to disable notification filter delivery: ${it.message}")
            }
        }

        Log.d("KeepAlive: system notification listener anchor connected")

        val shouldKeepBound = KeepAliveScheduler.onSystemAnchorConnected(this)
        if (!shouldKeepBound && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                requestUnbind()
                Log.d("KeepAlive: unbound system anchor (SOCKS keep-alive not active)")
            }.onFailure {
                Log.w("KeepAlive: requestUnbind failed: ${it.message}")
            }
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()

        if (connectedRef?.get() === this) {
            connectedRef = null
        }

        Log.d("KeepAlive: system notification listener anchor disconnected")

        if (KeepAliveScheduler.shouldHoldSystemAnchor(applicationContext)) {
            requestRebindCompat(applicationContext)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Intentionally no-op: this service never reads or processes notifications.
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // Intentionally no-op.
    }

    companion object {
        @Volatile
        private var connectedRef: WeakReference<KeepAliveNotificationListenerService>? = null

        fun isPermissionGranted(context: Context): Boolean {
            return runCatching {
                NotificationManagerCompat.getEnabledListenerPackages(context)
                    .contains(context.packageName)
            }.getOrDefault(false)
        }

        fun isConnected(): Boolean = connectedRef?.get() != null

        fun requestRebindCompat(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N)
                return

            if (!isPermissionGranted(context))
                return

            if (isConnected())
                return

            runCatching {
                requestRebind(
                    ComponentName(context, KeepAliveNotificationListenerService::class.java)
                )
                Log.d("KeepAlive: requested system anchor rebind")
            }.onFailure {
                Log.w("KeepAlive: requestRebind failed: ${it.message}")
            }
        }

        fun requestUnbindIfConnected() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N)
                return

            val service = connectedRef?.get() ?: return
            connectedRef = null

            runCatching {
                service.requestUnbind()
                Log.d("KeepAlive: requested system anchor unbind")
            }.onFailure {
                Log.w("KeepAlive: requestUnbind failed: ${it.message}")
            }
        }
    }
}
