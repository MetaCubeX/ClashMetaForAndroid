package com.github.kr328.clash.service.clash.module

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.compat.getColorCompat
import com.github.kr328.clash.common.compat.pendingIntentFlags
import com.github.kr328.clash.common.constants.Components
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.util.ticker
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.util.trafficDownload
import com.github.kr328.clash.core.util.trafficUpload
import com.github.kr328.clash.service.R
import com.github.kr328.clash.service.StatusProvider
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import java.util.concurrent.TimeUnit

class DynamicNotificationModule(service: Service) : Module<Unit>(service) {
    private val builder = NotificationCompat.Builder(service, StaticNotificationModule.CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_logo_service)
        .setOngoing(true)
        .setColor(service.getColorCompat(R.color.color_clash))
        .setOnlyAlertOnce(true)
        .setLocalOnly(true)
        .setShowWhen(false)
        .setContentTitle("Not Selected")
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(
            PendingIntent.getActivity(
                service,
                R.id.nf_clash_status,
                Intent().setComponent(Components.MAIN_ACTIVITY)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
            )
        )

    private val notificationManager = NotificationManagerCompat.from(service)
    private val serviceStore = ServiceStore(service)

    private var currentTitle: String = "Not Selected"
    private var lastPosted: Triple<String, String, String>? = null

    private fun update(force: Boolean = false) {
        val active = StatusProvider.currentProfile
        if (active != null) currentTitle = active else if (!force) return
        val now = Clash.queryTrafficNow()
        val total = Clash.queryTrafficTotal()
        val fullUnit = serviceStore.notificationFullUnits
        val sub = service.getString(
            R.string.clash_notification_used_summary,
            compactHeader(total.trafficDownload(), fullUnit),
            compactHeader(total.trafficUpload(), fullUnit),
        )
        val text = service.getString(R.string.clash_notification_speed_compact, "${compactTraffic(now.trafficDownload())}/s", "${compactTraffic(now.trafficUpload())}/s")
        val snap = Triple(currentTitle, text, sub)
        if (!force && snap == lastPosted) return
        lastPosted = snap
        notificationManager.notify(R.id.nf_clash_status, builder.setContentTitle(currentTitle).setContentText(text).setSubText(sub).build())
    }

    override suspend fun run() = coroutineScope {
        val screenToggle = receiveBroadcast(false, Channel.CONFLATED) {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val profileLoaded = receiveBroadcast(capacity = Channel.CONFLATED) {
            addAction(Intents.ACTION_PROFILE_LOADED)
        }
        var shouldUpdate = service.getSystemService<PowerManager>()?.isInteractive ?: true
        StatusProvider.currentProfile?.let { currentTitle = it; update(force = true) }
        val ticker = ticker(TimeUnit.SECONDS.toMillis(1))

        while (true) {
            select<Unit> {
                screenToggle.onReceive {
                    when (it.action) {
                        Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                            shouldUpdate = true
                            if (StatusProvider.currentProfile != null) {
                                update(force = true)
                            }
                        }
                        Intent.ACTION_SCREEN_OFF -> shouldUpdate = false
                    }
                }
                profileLoaded.onReceive { currentTitle = StatusProvider.currentProfile ?: "Not Selected"; update(force = true) }
                if (shouldUpdate) ticker.onReceive { update() }
            }
        }
    }

    companion object {
        internal fun compactTraffic(value: String): String =
            if (value.endsWith(" Bytes")) value.dropLast(4) else value

        internal fun compactHeader(value: String, fullUnit: Boolean): String {
            val s = compactTraffic(value)
            val sp = s.indexOf(' ')
            if (sp <= 0 || sp + 1 >= s.length) return s
            val dot = s.indexOfFirst { it == '.' || it == ',' }
            val end = if (dot !in 0 until sp) sp else if (dot >= 2) dot else if (dot + 2 <= sp && s[dot + 1] != '0') dot + 2 else dot
            val unitChar = s[sp + 1]
            val unit = if (fullUnit && unitChar != 'B') "${unitChar}B" else unitChar.toString()
            return s.substring(0, end) + unit
        }
    }
}