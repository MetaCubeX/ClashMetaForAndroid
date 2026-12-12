package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.github.kr328.clash.common.compat.getDrawableCompat
import com.github.kr328.clash.design.databinding.DesignSettingsCommonBinding
import com.github.kr328.clash.design.databinding.PreferenceClickableBinding
import com.github.kr328.clash.design.databinding.PreferenceLandingProxyBinding
import com.github.kr328.clash.design.dialog.requestModelTextInput
import com.github.kr328.clash.design.preference.*
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.service.model.LandingProxyEntry
import com.github.kr328.clash.service.model.LandingProxyType
import com.github.kr328.clash.service.store.ServiceStore
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class LandingProxySettingsDesign(
    context: Context,
    private val srvStore: ServiceStore,
) : Design<LandingProxySettingsDesign.Request>(context) {
    sealed class Request {
        object PickFrontGroup : Request()
        object Add : Request()
        data class Edit(val id: String) : Request()
    }

    private val binding = DesignSettingsCommonBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    private lateinit var frontGroup: ClickablePreference

    private val proxyList = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    /** Re-read the saved landing proxies and the one in use. */
    suspend fun reload() {
        val (entries, active) = withContext(Dispatchers.IO) {
            srvStore.landingProxies to srvStore.landingActive
        }

        render(entries, active?.takeIf { id -> entries.any { it.id == id } })
    }

    /**
     * Let the user pick the front group from [groups] (may be empty when the
     * profile could not be loaded), "auto", or a custom name.
     */
    suspend fun requestFrontGroup(groups: List<String>) {
        val current = withContext(Dispatchers.IO) { srvStore.landingFrontGroup }

        val items = buildList {
            add(context.getString(R.string.landing_front_group_auto))
            addAll(groups)
            add(context.getString(R.string.landing_front_group_custom))
        }

        val checked = when {
            current.isEmpty() -> 0
            current in groups -> groups.indexOf(current) + 1
            else -> items.size - 1
        }

        val index = suspendCancellableCoroutine<Int?> { ctx ->
            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(R.string.landing_front_group)
                .setSingleChoiceItems(items.toTypedArray(), checked) { dialog, which ->
                    ctx.resume(which)

                    dialog.dismiss()
                }
                .setNegativeButton(R.string.cancel) { _, _ -> }
                .show()

            dialog.setOnDismissListener {
                if (!ctx.isCompleted)
                    ctx.resume(null)
            }

            ctx.invokeOnCancellation {
                dialog.dismiss()
            }
        } ?: return

        val value = when (index) {
            0 -> ""
            items.size - 1 -> context.requestModelTextInput(
                initial = current,
                title = context.getText(R.string.landing_front_group),
                reset = null,
                hint = context.getText(R.string.landing_front_group),
            )?.trim() ?: return
            else -> groups[index - 1]
        }

        withContext(Dispatchers.IO) {
            srvStore.landingFrontGroup = value
        }

        updateFrontGroupSummary(value)
    }

    private fun updateFrontGroupSummary(value: String) {
        frontGroup.summary = value.ifEmpty {
            context.getString(R.string.landing_front_group_auto)
        }
    }

    private fun select(id: String?) {
        launch(Dispatchers.Main) {
            withContext(Dispatchers.IO) {
                srvStore.landingActive = id
            }

            reload()
        }
    }

    private fun render(entries: List<LandingProxyEntry>, active: String?) {
        proxyList.removeAllViews()

        addProxyRow(
            title = context.getString(R.string.landing_proxy_off),
            summary = null,
            checked = active == null,
            onEdit = null,
        ) {
            select(null)
        }

        entries.forEach { entry ->
            addProxyRow(
                title = entry.displayName,
                summary = summaryOf(entry),
                checked = entry.id == active,
                onEdit = { requests.trySend(Request.Edit(entry.id)) },
            ) {
                select(entry.id)
            }
        }

        val add = PreferenceClickableBinding.inflate(context.layoutInflater, proxyList, false)

        add.iconView.background = context.getDrawableCompat(R.drawable.ic_baseline_add)
        add.titleView.text = context.getString(R.string.landing_proxy_add)
        add.summaryView.visibility = View.GONE
        add.root.setOnClickListener {
            requests.trySend(Request.Add)
        }

        proxyList.addView(add.root)
    }

    private fun addProxyRow(
        title: CharSequence,
        summary: CharSequence?,
        checked: Boolean,
        onEdit: (() -> Unit)?,
        onClick: () -> Unit,
    ) {
        val row = PreferenceLandingProxyBinding.inflate(context.layoutInflater, proxyList, false)

        row.radioView.isChecked = checked
        row.titleView.text = title
        row.summaryView.text = summary
        row.summaryView.visibility = if (summary == null) View.GONE else View.VISIBLE
        row.root.setOnClickListener { onClick() }

        if (onEdit == null) {
            row.editView.visibility = View.GONE
        } else {
            row.editView.setOnClickListener { onEdit() }
        }

        proxyList.addView(row.root)
    }

    private fun summaryOf(entry: LandingProxyEntry): String {
        val type = context.getString(
            when (entry.type) {
                LandingProxyType.Http -> R.string.landing_type_http
                LandingProxyType.Https -> R.string.landing_type_https
                LandingProxyType.Socks5 -> R.string.landing_type_socks5
            }
        )

        return if (entry.name.isBlank()) type else "$type · ${entry.server.trim()}:${entry.port}"
    }

    init {
        binding.surface = surface

        binding.activityBarLayout.applyFrom(context)

        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        val screen = preferenceScreen(context) {
            frontGroup = clickable(
                title = R.string.landing_front_group,
            ) {
                clicked {
                    requests.trySend(Request.PickFrontGroup)
                }
            }

            category(R.string.landing_proxy_list)

            addElement(object : Preference {
                override val view: View
                    get() = proxyList
            })

            launch(Dispatchers.Main) {
                val group = withContext(Dispatchers.IO) { srvStore.landingFrontGroup }

                updateFrontGroupSummary(group)
            }
        }

        binding.content.addView(screen.root)
    }
}
