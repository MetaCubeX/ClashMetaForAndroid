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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import java.util.concurrent.TimeUnit

class DynamicNotificationModule(service: Service) : Module<Unit>(service) {
    private val builder = NotificationCompat.Builder(service, StaticNotificationModule.CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_logo_service)
        .setOngoing(true)
        .setLocalOnly(true)
        .setColor(service.getColorCompat(R.color.color_clash))
        .setOnlyAlertOnce(true)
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

    private var currentTitle: String = "Not Selected"
    private var lastPostedTitle: String? = null
    private var lastPostedContent: String? = null
    private var lastPostedSubText: String? = null

    private fun compactTraffic(value: String): String {
        return if (value.endsWith(" Bytes")) value.dropLast(4) else value
    }

    private fun compactHeaderTraffic(value: String): String {
        val space = value.indexOf(' ')
        if (space <= 0 || space + 1 >= value.length) {
            return value
        }
        val unit = value[space + 1]
        val dot = value.indexOf('.')
        val end = when {
            dot < 0 || dot >= space -> space
            dot >= 2 -> dot
            dot + 2 <= space && value[dot + 1] != '0' -> dot + 2
            else -> dot
        }
        return buildString(end + 1) {
            append(value, 0, end)
            append(unit)
        }
    }

    private fun update(force: Boolean = false) {
        val activeProfile = StatusProvider.currentProfile
        if (activeProfile != null) {
            currentTitle = activeProfile
        } else if (!force) {
            return
        }

        val now = Clash.queryTrafficNow()
        val total = Clash.queryTrafficTotal()

        val downloadSpeed = "${compactTraffic(now.trafficDownload())}/s"
        val uploadSpeed = "${compactTraffic(now.trafficUpload())}/s"
        val downloaded = compactHeaderTraffic(compactTraffic(total.trafficDownload()))
        val uploaded = compactHeaderTraffic(compactTraffic(total.trafficUpload()))

        val subText = service.getString(
            R.string.clash_notification_used_summary,
            downloaded, uploaded
        )
        val contentText = service.getString(
            R.string.clash_notification_speed_compact,
            downloadSpeed, uploadSpeed
        )

        // Skip redundant notification updates when rendered text is unchanged.
        if (!force &&
            currentTitle == lastPostedTitle &&
            contentText == lastPostedContent &&
            subText == lastPostedSubText
        ) {
            return
        }

        lastPostedTitle = currentTitle
        lastPostedContent = contentText
        lastPostedSubText = subText

        val notification = builder
            .setContentTitle(currentTitle)
            .setContentText(contentText)
            .setSubText(subText)
            .build()

        notificationManager.notify(R.id.nf_clash_status, notification)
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

        StatusProvider.currentProfile?.let {
            currentTitle = it
            update(force = true)
        }

        val ticker = ticker(TimeUnit.SECONDS.toMillis(1))

        while (true) {
            select<Unit> {
                screenToggle.onReceive {
                    when (it.action) {
                        Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                            shouldUpdate = true
                            update(force = true)
                        }
                        Intent.ACTION_SCREEN_OFF ->
                            shouldUpdate = false
                    }
                }
                profileLoaded.onReceive {
                    currentTitle = StatusProvider.currentProfile ?: "Not selected"
                    update(force = true)
                }
                if (shouldUpdate) {
                    ticker.onReceive {
                        update()
                    }
                }
            }
        }
    }
}