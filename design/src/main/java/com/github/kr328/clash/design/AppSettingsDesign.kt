package com.github.kr328.clash.design

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.view.View
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import com.github.kr328.clash.design.databinding.DesignSettingsCommonBinding
import com.github.kr328.clash.design.model.Behavior
import com.github.kr328.clash.design.model.DarkMode
import com.github.kr328.clash.design.preference.*
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.service.store.ServiceStore

class AppSettingsDesign(
    context: Context,
    uiStore: UiStore,
    srvStore: ServiceStore,
    behavior: Behavior,
    running: Boolean,
    onHideIconChange: (hide: Boolean) -> Unit,
    onKeepAliveChange: (enabled: Boolean) -> Unit,
) : Design<AppSettingsDesign.Request>(context) {
    enum class Request {
        ReCreateAllActivities,
        RequestNotificationListenerPermission,
        RequestIgnoreBatteryOptimization,
        OpenAppBackgroundSettings,
    }

    private val binding = DesignSettingsCommonBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    init {
        binding.surface = surface

        binding.activityBarLayout.applyFrom(context)

        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        val screen = preferenceScreen(context) {
            category(R.string.behavior)

            switch(
                value = behavior::autoRestart,
                icon = R.drawable.ic_baseline_restore,
                title = R.string.auto_restart,
                summary = R.string.allow_clash_auto_restart,
            )

            category(R.string.interface_)

            selectableList(
                value = uiStore::darkMode,
                values = DarkMode.values(),
                valuesText = arrayOf(
                    R.string.follow_system_android_10,
                    R.string.always_light,
                    R.string.always_dark
                ),
                icon = R.drawable.ic_baseline_brightness_4,
                title = R.string.dark_mode
            ) {
                listener = OnChangedListener {
                    requests.trySend(Request.ReCreateAllActivities)
                }
            }

            switch(
                value = uiStore::hideAppIcon,
                icon = R.drawable.ic_baseline_hide,
                title = R.string.hide_app_icon_title,
                summary = R.string.hide_app_icon_desc,
            ) {
                listener = OnChangedListener {
                    onHideIconChange(uiStore::hideAppIcon.get())
                }
            }

            switch(
                value = uiStore::hideFromRecents,
                icon = R.drawable.ic_baseline_stack,
                title = R.string.hide_from_recents_title,
                summary = R.string.hide_from_recents_desc,
            ) {
                listener = OnChangedListener {
                    requests.trySend(Request.ReCreateAllActivities)
                }
            }

            category(R.string.service)

            switch(
                value = srvStore::dynamicNotification,
                icon = R.drawable.ic_baseline_domain,
                title = R.string.show_traffic,
                summary = R.string.show_traffic_summary
            ) {
                enabled = !running
            }

            switch(
                value = srvStore::keepAlive,
                icon = R.drawable.ic_baseline_sync,
                title = R.string.keep_alive,
                summary = R.string.keep_alive_summary,
            ) {
                listener = OnChangedListener {
                    onKeepAliveChange(srvStore.keepAlive)
                }
            }

            val notificationListenerGranted = runCatching {
                NotificationManagerCompat.getEnabledListenerPackages(context)
                    .contains(context.packageName)
            }.getOrDefault(false)

            clickable(
                title = R.string.notification_listener_anchor,
                icon = R.drawable.ic_baseline_vpn_lock,
                summary = if (notificationListenerGranted)
                    R.string.notification_listener_granted
                else
                    R.string.notification_listener_required,
            ) {
                clicked {
                    requests.trySend(Request.RequestNotificationListenerPermission)
                }
            }

            val ignoringBatteryOptimizations = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                context.getSystemService<PowerManager>()
                    ?.isIgnoringBatteryOptimizations(context.packageName) == true
            } else {
                true
            }

            clickable(
                title = R.string.battery_optimization,
                icon = R.drawable.ic_baseline_flash_on,
                summary = if (ignoringBatteryOptimizations)
                    R.string.battery_optimization_ignored
                else
                    R.string.battery_optimization_required,
            ) {
                clicked {
                    requests.trySend(Request.RequestIgnoreBatteryOptimization)
                }
            }

            clickable(
                title = R.string.app_background_settings,
                icon = R.drawable.ic_baseline_settings,
                summary = R.string.app_background_settings_summary,
            ) {
                clicked {
                    requests.trySend(Request.OpenAppBackgroundSettings)
                }
            }
        }

        binding.content.addView(screen.root)
    }
}
