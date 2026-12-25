package com.github.kr328.clash.service.keepalive

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.compat.getColorCompat
import com.github.kr328.clash.common.compat.pendingIntentFlags
import com.github.kr328.clash.common.compat.startForegroundServiceCompat
import com.github.kr328.clash.common.constants.Components
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.service.ClashService
import com.github.kr328.clash.service.R
import com.github.kr328.clash.service.StatusProvider
import com.github.kr328.clash.service.store.ServiceStore

/**
 * Low-power multi-layer background keep-alive scheduler dedicated to SOCKS mode (`ClashService`).
 *
 * VPN mode (`TunService`) relies on Android's system-managed `VpnService` lifecycle and is
 * deliberately excluded from this scheduler.
 *
 * Key design choices for Android 12+ and strict OEM ROMs (ColorOS/OPlus, MIUI, OriginOS):
 * 1. Zero persistent wake locks and zero wakeup alarms:
 *    Frequent `*_WAKEUP` alarms trigger OEM high-power force-stop policies (which wipe all alarms
 *    and jobs). Fallback checks therefore use non-wakeup `AlarmManager.ELAPSED_REALTIME` (15 min,
 *    zero `alarm_wakeup_count`).
 * 2. Event-driven recovery:
 *    - Optional system-bound `KeepAliveNotificationListenerService` (zero notification reading)
 *      for process-priority elevation, `PROC_STATE_PERSISTENT` FGS restart exemption, and fast
 *      rebind recovery after abnormal kills;
 *    - `ConnectivityManager` PendingIntent network callback (API 26+) for zero-wakeup recovery on
 *      network changes;
 *    - Persisted 30-minute `JobScheduler` watchdog (`KeepAliveJobService`) for Doze/reboot fallback;
 *    - `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, and `onTaskRemoved` hooks.
 * 3. Smart restart backoff (0s -> 5s -> 15s -> 45s -> 120s within a 10-minute window, reset after
 *    3 minutes of healthy uptime) to avoid rapid restart loops under transient memory pressure.
 */
object KeepAliveScheduler {
    const val MODE_CLASH = "clash"

    internal const val ACTION_HEARTBEAT = "com.github.kr328.clash.service.action.KEEP_ALIVE_HEARTBEAT"
    internal const val ACTION_RECOVERY_RETRY = "com.github.kr328.clash.service.action.KEEP_ALIVE_RECOVERY_RETRY"
    internal const val ACTION_NETWORK_CHECK = "com.github.kr328.clash.service.action.KEEP_ALIVE_NETWORK_CHECK"
    internal const val ACTION_PREFERENCE_CHANGED = "com.github.kr328.clash.service.action.KEEP_ALIVE_PREFERENCE_CHANGED"

    private const val HEARTBEAT_REQUEST_CODE = 0x4b41
    private const val RECOVERY_REQUEST_CODE = 0x4b42
    private const val NETWORK_REQUEST_CODE = 0x4b43

    internal const val WATCHDOG_JOB_ID = 0x4b41
    internal const val RECOVERY_JOB_ID = 0x4b42

    // Non-wakeup fallback alarm interval (15 min): does not wake sleeping CPUs (0 alarm wakeups).
    private const val FALLBACK_ALARM_INTERVAL_MS = 15 * 60_000L
    // Persisted JobScheduler watchdog interval (30 min).
    private const val WATCHDOG_JOB_INTERVAL_MS = 30 * 60_000L

    // Rapid-restart backoff window and stepped delays.
    private const val RESTART_BACKOFF_WINDOW_MS = 10 * 60_000L
    private const val HEALTHY_RESET_UPTIME_MS = 3 * 60_000L
    private val RESTART_BACKOFF_DELAYS_MS = longArrayOf(0L, 5_000L, 15_000L, 45_000L, 120_000L)

    // Cooldown for screen-off Go memory trimming.
    private const val SCREEN_OFF_TRIM_MIN_INTERVAL_MS = 10 * 60_000L

    private const val NOTIFICATION_CHANNEL_ID = "clash_keep_alive_channel"
    private val NOTIFICATION_ID = R.id.nf_keep_alive_alert

    @Volatile
    private var serviceStartedElapsedMs: Long = 0L

    @Volatile
    private var lastScreenOffTrimElapsedMs: Long = 0L

    @Volatile
    private var lastNetworkCheckElapsedMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingInProcessRetry: Runnable? = null

    @Synchronized
    fun onServiceStarted(context: Context) {
        val app = context.applicationContext
        val store = ServiceStore(context)

        serviceStartedElapsedMs = SystemClock.elapsedRealtime()
        store.keepAliveMode = MODE_CLASH

        cancelRestartBlockedNotification(app)
        cancelRecoveryRetry(app)

        if (!store.keepAlive) {
            Log.d("KeepAlive: disabled by user")

            return
        }

        armAllLayers(app)

        Log.d("KeepAlive: armed for SOCKS mode (non-wakeup fallback=${FALLBACK_ALARM_INTERVAL_MS}ms, watchdog=${WATCHDOG_JOB_INTERVAL_MS}ms, anchorGranted=${KeepAliveNotificationListenerService.isPermissionGranted(app)})")
    }

    /**
     * Called on intentional stop (user request or configuration failure): disarms all layers and
     * unbinds the system anchor cleanly.
     */
    @Synchronized
    fun onServiceStopped(context: Context) {
        val app = context.applicationContext
        val store = ServiceStore(context)

        serviceStartedElapsedMs = 0L
        store.keepAliveMode = ""
        store.keepAliveRestartCount = 0
        store.keepAliveRestartWindowStart = 0L

        disarmAllLayers(app)

        Log.d("KeepAlive: stopped cleanly")
    }

    /**
     * Called on unexpected `onDestroy()` (not triggered by user stop or config failure): preserves
     * keep-alive state and schedules a backoff recovery attempt.
     */
    @Synchronized
    fun onServiceUnexpectedDestroy(context: Context) {
        val app = context.applicationContext
        val store = ServiceStore(context)

        serviceStartedElapsedMs = 0L

        if (!store.keepAlive || store.keepAliveMode != MODE_CLASH || !StatusProvider.shouldStartClashOnBoot) {
            disarmAllLayers(app)

            return
        }

        if (StatusProvider.serviceRunning && !StatusProvider.clashServiceRunning) {
            store.keepAliveMode = ""
            disarmAllLayers(app)

            return
        }

        Log.w("KeepAlive: ClashService destroyed unexpectedly, scheduling recovery")

        scheduleFallbackAlarm(app)
        ensureWatchdogJob(app)
        registerNetworkCallback(app)
        KeepAliveNotificationListenerService.requestRebindCompat(app)

        val delayMs = computeNextRestartDelayMs(store).coerceAtLeast(3_000L)
        scheduleRecoveryRetry(app, delayMs)
    }

    @Synchronized
    fun onTaskRemoved(context: Context) {
        val app = context.applicationContext
        val store = ServiceStore(context)

        if (!store.keepAlive || store.keepAliveMode != MODE_CLASH)
            return

        armAllLayers(app)

        Log.d("KeepAlive: task removed, keep-alive layers reinforced")
    }

    fun requestApply(context: Context) {
        val app = context.applicationContext

        app.sendBroadcast(
            Intent(app, KeepAliveReceiver::class.java)
                .setAction(ACTION_PREFERENCE_CHANGED)
        )
    }

    @Synchronized
    fun applyPreference(context: Context) {
        val app = context.applicationContext
        val store = ServiceStore(app)

        if (!store.keepAlive) {
            disarmAllLayers(app)

            Log.d("KeepAlive: disabled by preference, released all keep-alive resources")

            return
        }

        val mode = store.keepAliveMode

        if (!StatusProvider.clashServiceRunning || mode != MODE_CLASH) {
            Log.d("KeepAlive: enabled by preference, waiting for SOCKS service to start")

            return
        }

        armAllLayers(app)

        Log.d("KeepAlive: enabled by preference for active SOCKS service")
    }

    @Synchronized
    fun shouldHoldSystemAnchor(context: Context): Boolean {
        val store = ServiceStore(context.applicationContext)

        if (!store.keepAlive || store.keepAliveMode != MODE_CLASH)
            return false

        if (StatusProvider.serviceRunning && !StatusProvider.clashServiceRunning)
            return false

        return StatusProvider.clashServiceRunning || StatusProvider.shouldStartClashOnBoot
    }

    /**
     * Invoked when `KeepAliveNotificationListenerService` connects.
     * Returns `true` to keep the binding active, or `false` to unbind immediately.
     */
    @Synchronized
    fun onSystemAnchorConnected(context: Context): Boolean {
        val app = context.applicationContext
        val store = ServiceStore(app)

        if (!store.keepAlive || store.keepAliveMode != MODE_CLASH) {
            return false
        }

        if (StatusProvider.serviceRunning && !StatusProvider.clashServiceRunning) {
            store.keepAliveMode = ""
            disarmAllLayers(app)

            return false
        }

        if (!StatusProvider.clashServiceRunning && !StatusProvider.shouldStartClashOnBoot) {
            return false
        }

        onCheckAlive(app, "system_anchor", allowImmediate = true)

        return true
    }

    /**
     * Rate-limits screen-off Go GC / `FreeOSMemory()` trimming (>= 10 min cooldown) to shed idle
     * pages before standby memory sweeps without waking the device.
     */
    fun shouldTrimMemoryOnScreenOff(context: Context): Boolean {
        val store = ServiceStore(context)
        if (!store.keepAlive || !StatusProvider.clashServiceRunning)
            return false

        val now = SystemClock.elapsedRealtime()
        if (now - lastScreenOffTrimElapsedMs < SCREEN_OFF_TRIM_MIN_INTERVAL_MS)
            return false

        lastScreenOffTrimElapsedMs = now

        return true
    }

    @Synchronized
    fun onNetworkCallbackEvent(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (StatusProvider.clashServiceRunning) {
            maybeResetBackoffIfHealthy(context)

            return
        }

        if (now - lastNetworkCheckElapsedMs < 10_000L)
            return

        lastNetworkCheckElapsedMs = now

        onCheckAlive(context, "network_callback", allowImmediate = true)
    }

    @Synchronized
    fun onCheckAlive(
        context: Context,
        source: String,
        allowImmediate: Boolean = true,
        ignoreDelay: Boolean = false,
        resetBackoff: Boolean = false
    ) {
        val app = context.applicationContext
        val store = ServiceStore(app)

        if (!store.keepAlive) {
            Log.d("KeepAlive[$source]: disabled, disarming")
            disarmAllLayers(app)

            return
        }

        val mode = store.keepAliveMode

        if (mode != MODE_CLASH || !StatusProvider.shouldStartClashOnBoot) {
            Log.d("KeepAlive[$source]: no active SOCKS service expected (mode=$mode, bootLock=${StatusProvider.shouldStartClashOnBoot}), disarming")
            disarmAllLayers(app)

            return
        }

        // Another service (TunService / VPN) is active: detach SOCKS keep-alive cleanly.
        if (StatusProvider.serviceRunning && !StatusProvider.clashServiceRunning) {
            Log.d("KeepAlive[$source]: VPN service is active, detaching SOCKS keep-alive")
            store.keepAliveMode = ""
            disarmAllLayers(app)

            return
        }

        if (StatusProvider.clashServiceRunning) {
            maybeResetBackoffIfHealthy(app)
            cancelRestartBlockedNotification(app)
            scheduleFallbackAlarm(app)
            ensureWatchdogJob(app)
            registerNetworkCallback(app)
            KeepAliveNotificationListenerService.requestRebindCompat(app)

            return
        }

        if (resetBackoff) {
            resetBackoff(store)
        }

        // SOCKS service is expected but not running; recover with backoff protection.
        val delayMs = if (ignoreDelay || resetBackoff) {
            0L
        } else {
            computeNextRestartDelayMs(store)
        }

        if (!allowImmediate || delayMs > 0L) {
            val effectiveDelay = delayMs.coerceAtLeast(3_000L)
            Log.i("KeepAlive[$source]: SOCKS service stopped, scheduling backoff recovery in ${effectiveDelay}ms (recentRestarts=${store.keepAliveRestartCount})")
            scheduleRecoveryRetry(app, effectiveDelay)
            scheduleFallbackAlarm(app)
            ensureWatchdogJob(app)

            return
        }

        Log.i("KeepAlive[$source]: SOCKS service is not running, restarting now")

        recordRestartAttempt(store)

        val started = startClashService(app)
        if (!started) {
            scheduleRecoveryJob(app, 15_000L)
        }

        scheduleFallbackAlarm(app)
        ensureWatchdogJob(app)
        registerNetworkCallback(app)
        KeepAliveNotificationListenerService.requestRebindCompat(app)
    }

    private fun armAllLayers(app: Context) {
        scheduleFallbackAlarm(app)
        ensureWatchdogJob(app)
        registerNetworkCallback(app)
        KeepAliveNotificationListenerService.requestRebindCompat(app)
    }

    private fun disarmAllLayers(app: Context) {
        cancelFallbackAlarm(app)
        cancelRecoveryRetry(app)
        cancelJobs(app)
        unregisterNetworkCallback(app)
        cancelRestartBlockedNotification(app)
        KeepAliveNotificationListenerService.requestUnbindIfConnected()
    }

    private fun maybeResetBackoffIfHealthy(context: Context) {
        val startedAt = serviceStartedElapsedMs
        if (startedAt <= 0L)
            return

        if (SystemClock.elapsedRealtime() - startedAt < HEALTHY_RESET_UPTIME_MS)
            return

        val store = ServiceStore(context.applicationContext)
        if (store.keepAliveRestartCount != 0) {
            resetBackoff(store)
            Log.d("KeepAlive: SOCKS service healthy for >=3min, reset restart backoff")
        }
    }

    private fun computeNextRestartDelayMs(store: ServiceStore): Long {
        val now = System.currentTimeMillis()
        val windowStart = store.keepAliveRestartWindowStart
        val count = if (windowStart <= 0L || now < windowStart || now - windowStart > RESTART_BACKOFF_WINDOW_MS) {
            0
        } else {
            store.keepAliveRestartCount.coerceAtLeast(0)
        }

        val idx = count.coerceAtMost(RESTART_BACKOFF_DELAYS_MS.lastIndex)
        return RESTART_BACKOFF_DELAYS_MS[idx]
    }

    private fun recordRestartAttempt(store: ServiceStore) {
        val now = System.currentTimeMillis()
        val windowStart = store.keepAliveRestartWindowStart
        if (windowStart <= 0L || now < windowStart || now - windowStart > RESTART_BACKOFF_WINDOW_MS) {
            store.keepAliveRestartWindowStart = now
            store.keepAliveRestartCount = 1
        } else {
            store.keepAliveRestartCount = (store.keepAliveRestartCount + 1).coerceAtMost(10)
        }
    }

    private fun resetBackoff(store: ServiceStore) {
        store.keepAliveRestartWindowStart = 0L
        store.keepAliveRestartCount = 0
    }

    private fun startClashService(context: Context): Boolean {
        return try {
            context.startForegroundServiceCompat(ClashService::class.intent)
            true
        } catch (e: Exception) {
            Log.e("KeepAlive: unable to restart SOCKS service: ${e.message}", e)
            notifyRestartBlocked(context)
            false
        }
    }

    private fun fallbackAlarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, KeepAliveReceiver::class.java)
            .setAction(ACTION_HEARTBEAT)

        return PendingIntent.getBroadcast(
            context,
            HEARTBEAT_REQUEST_CODE,
            intent,
            pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
        )
    }

    private fun recoveryRetryPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, KeepAliveReceiver::class.java)
            .setAction(ACTION_RECOVERY_RETRY)

        return PendingIntent.getBroadcast(
            context,
            RECOVERY_REQUEST_CODE,
            intent,
            pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
        )
    }

    private fun networkCallbackPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, KeepAliveReceiver::class.java)
            .setAction(ACTION_NETWORK_CHECK)

        return PendingIntent.getBroadcast(
            context,
            NETWORK_REQUEST_CODE,
            intent,
            pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT, mutable = true)
        )
    }

    /**
     * Uses non-wakeup `AlarmManager.ELAPSED_REALTIME` (type 3) so sleeping CPUs are never woken
     * and `alarm_wakeup_count` remains zero.
     */
    private fun scheduleFallbackAlarm(context: Context) {
        val alarmManager = context.getSystemService<AlarmManager>() ?: return
        val triggerAt = SystemClock.elapsedRealtime() + FALLBACK_ALARM_INTERVAL_MS
        val operation = fallbackAlarmPendingIntent(context)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, triggerAt, operation)
            } else {
                alarmManager.set(AlarmManager.ELAPSED_REALTIME, triggerAt, operation)
            }
        } catch (e: Exception) {
            Log.w("KeepAlive: unable to schedule non-wakeup fallback alarm: ${e.message}", e)
        }
    }

    private fun cancelFallbackAlarm(context: Context) {
        context.getSystemService<AlarmManager>()?.cancel(fallbackAlarmPendingIntent(context))
    }

    private fun scheduleRecoveryRetry(context: Context, delayMs: Long) {
        val app = context.applicationContext

        // Use an in-process Handler for accurate short backoff when `:background` is alive
        // (e.g. just rebound by the system anchor), backed by a non-wakeup alarm fallback.
        pendingInProcessRetry?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            pendingInProcessRetry = null
            onCheckAlive(app, "inproc_recovery_retry", allowImmediate = true, ignoreDelay = true)
        }
        pendingInProcessRetry = task
        mainHandler.postDelayed(task, delayMs)

        val alarmManager = app.getSystemService<AlarmManager>() ?: return
        val triggerAt = SystemClock.elapsedRealtime() + delayMs
        val operation = recoveryRetryPendingIntent(app)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, triggerAt, operation)
            } else {
                alarmManager.set(AlarmManager.ELAPSED_REALTIME, triggerAt, operation)
            }
        } catch (e: Exception) {
            Log.w("KeepAlive: unable to schedule recovery alarm, falling back to job: ${e.message}", e)
            scheduleRecoveryJob(app, delayMs)
        }
    }

    private fun cancelRecoveryRetry(context: Context) {
        pendingInProcessRetry?.let { mainHandler.removeCallbacks(it) }
        pendingInProcessRetry = null
        context.getSystemService<AlarmManager>()?.cancel(recoveryRetryPendingIntent(context))
        context.getSystemService<JobScheduler>()?.cancel(RECOVERY_JOB_ID)
    }

    private fun scheduleWatchdogJob(context: Context) {
        val jobScheduler = context.getSystemService<JobScheduler>() ?: return

        val jobInfo = JobInfo.Builder(
            WATCHDOG_JOB_ID,
            ComponentName(context, KeepAliveJobService::class.java)
        )
            .setPeriodic(WATCHDOG_JOB_INTERVAL_MS)
            .setPersisted(true)
            .build()

        try {
            jobScheduler.schedule(jobInfo)
        } catch (e: Exception) {
            Log.w("KeepAlive: unable to schedule watchdog job: ${e.message}", e)
        }
    }

    private fun ensureWatchdogJob(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val jobScheduler = context.getSystemService<JobScheduler>() ?: return
            val existing = jobScheduler.getPendingJob(WATCHDOG_JOB_ID)
            if (existing != null && existing.intervalMillis == WATCHDOG_JOB_INTERVAL_MS)
                return
        }

        scheduleWatchdogJob(context)
    }

    private fun scheduleRecoveryJob(context: Context, delayMs: Long) {
        val jobScheduler = context.getSystemService<JobScheduler>() ?: return

        val jobInfo = JobInfo.Builder(
            RECOVERY_JOB_ID,
            ComponentName(context, KeepAliveJobService::class.java)
        )
            .setMinimumLatency(delayMs)
            .setOverrideDeadline(delayMs + 30_000L)
            .build()

        try {
            jobScheduler.schedule(jobInfo)
        } catch (e: Exception) {
            Log.w("KeepAlive: unable to schedule recovery job: ${e.message}", e)
        }
    }

    private fun cancelJobs(context: Context) {
        val jobScheduler = context.getSystemService<JobScheduler>() ?: return
        jobScheduler.cancel(WATCHDOG_JOB_ID)
        jobScheduler.cancel(RECOVERY_JOB_ID)
    }

    private fun registerNetworkCallback(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
            return

        val cm = context.getSystemService<ConnectivityManager>() ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        runCatching {
            cm.registerNetworkCallback(request, networkCallbackPendingIntent(context))
        }.onFailure {
            Log.w("KeepAlive: unable to register network recovery callback: ${it.message}")
        }
    }

    private fun unregisterNetworkCallback(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
            return

        val cm = context.getSystemService<ConnectivityManager>() ?: return

        runCatching {
            cm.unregisterNetworkCallback(networkCallbackPendingIntent(context))
        }
    }

    private fun cancelRestartBlockedNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    private fun notifyRestartBlocked(context: Context) {
        val manager = NotificationManagerCompat.from(context)

        if (!manager.areNotificationsEnabled())
            return

        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(
                NOTIFICATION_CHANNEL_ID,
                NotificationManagerCompat.IMPORTANCE_HIGH
            )
                .setName(context.getString(R.string.keep_alive_channel))
                .setDescription(context.getString(R.string.keep_alive_channel_description))
                .build()
        )

        val contentIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent().setComponent(Components.MAIN_ACTIVITY)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
        )

        val notification = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_logo_service)
            .setColor(context.getColorCompat(R.color.color_clash))
            .setContentTitle(context.getString(R.string.keep_alive_restart_failed_title))
            .setContentText(context.getString(R.string.keep_alive_restart_failed_text))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w("KeepAlive: unable to post restart failure notification: ${e.message}", e)
        }
    }
}
