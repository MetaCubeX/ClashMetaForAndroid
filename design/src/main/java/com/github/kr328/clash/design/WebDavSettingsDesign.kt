package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import com.github.kr328.clash.design.databinding.DesignSettingsCommonBinding
import com.github.kr328.clash.design.preference.*
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import java.text.SimpleDateFormat
import java.util.*

class WebDavSettingsDesign(
    context: Context,
    uiStore: UiStore,
) : Design<WebDavSettingsDesign.Request>(context) {
    enum class Request {
        Sync,
    }

    private val binding = DesignSettingsCommonBinding
        .inflate(context.layoutInflater, context.root, false)

    private lateinit var syncPreference: ClickablePreference

    override val root: View
        get() = binding.root

    init {
        binding.surface = surface

        binding.activityBarLayout.applyFrom(context)

        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        val screen = preferenceScreen(context) {
            category(R.string.webdav_server)

            editableText(
                value = uiStore::webdavUrl,
                adapter = NullableTextAdapter.NonNullString,
                title = R.string.webdav_url,
                icon = R.drawable.ic_baseline_domain,
                placeholder = R.string.webdav_url_placeholder,
            )

            editableText(
                value = uiStore::webdavUsername,
                adapter = NullableTextAdapter.NonNullString,
                title = R.string.webdav_username,
                icon = R.drawable.ic_baseline_key,
            )

            editableText(
                value = uiStore::webdavPassword,
                adapter = NullableTextAdapter.NonNullString,
                title = R.string.webdav_password,
                icon = R.drawable.ic_baseline_key,
            )

            category(R.string.webdav_sync)

            syncPreference = clickable(
                title = R.string.webdav_sync_now,
                icon = R.drawable.ic_baseline_sync,
            ) {
                clicked {
                    requests.trySend(Request.Sync)
                }
            }

            if (uiStore.webdavLastSync > 0) {
                val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                val date = Date(uiStore.webdavLastSync * 1000L)

                syncPreference.summary =
                    context.getString(R.string.webdav_last_sync, format.format(date))
            }

            tips(R.string.webdav_tips)
        }

        binding.content.addView(screen.root)
    }

    fun setSyncing(syncing: Boolean) {
        syncPreference.enabled = !syncing

        if (syncing) {
            syncPreference.summary = context.getText(R.string.webdav_syncing)
        }
    }

    fun showSyncResult(updated: Int, created: Int, failed: Int) {
        syncPreference.summary =
            context.getString(R.string.webdav_sync_result, updated, created, failed)
    }

    fun showSyncFailed(message: String) {
        syncPreference.summary = context.getString(R.string.webdav_sync_failed, message)
    }
}
