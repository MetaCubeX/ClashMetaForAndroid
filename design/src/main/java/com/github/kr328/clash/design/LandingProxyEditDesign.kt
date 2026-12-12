package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import com.github.kr328.clash.design.databinding.DesignLandingProxyEditBinding
import com.github.kr328.clash.design.preference.*
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.service.model.LandingProxyEntry
import com.github.kr328.clash.service.model.LandingProxyType
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class LandingProxyEditDesign(
    context: Context,
    initial: LandingProxyEntry,
    isNew: Boolean,
) : Design<LandingProxyEditDesign.Request>(context) {
    enum class Request {
        Save, Delete
    }

    /** Mutable copy of the entry being edited, bound to the preferences. */
    private class Draft(entry: LandingProxyEntry) {
        val id = entry.id

        @Volatile var name = entry.name
        @Volatile var type = entry.type
        @Volatile var server = entry.server
        @Volatile var port = entry.port
        @Volatile var username = entry.username
        @Volatile var password = entry.password
        @Volatile var skipCertVerify = entry.skipCertVerify
        @Volatile var sni = entry.sni
        @Volatile var udp = entry.udp

        fun toEntry() = LandingProxyEntry(
            id = id,
            name = name,
            type = type,
            server = server,
            port = port,
            username = username,
            password = password,
            skipCertVerify = skipCertVerify,
            sni = sni,
            udp = udp,
        )
    }

    private val binding = DesignLandingProxyEditBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    private val draft = Draft(initial)

    val entry: LandingProxyEntry
        get() = draft.toEntry()

    suspend fun requestDelete(): Boolean = confirm(
        title = context.getString(R.string.landing_proxy_delete_confirm),
        message = null,
        positive = R.string.delete,
    )

    suspend fun requestExitWithoutSaving(): Boolean = confirm(
        title = context.getString(R.string.exit_without_save),
        message = context.getString(R.string.exit_without_save_warning),
        positive = R.string.ok,
    )

    private suspend fun confirm(title: String, message: String?, positive: Int): Boolean {
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { ctx ->
                val dialog = MaterialAlertDialogBuilder(context)
                    .setTitle(title)
                    .apply { if (message != null) setMessage(message) }
                    .setCancelable(true)
                    .setPositiveButton(positive) { _, _ -> ctx.resume(true) }
                    .setNegativeButton(R.string.cancel) { _, _ -> }
                    .setOnDismissListener { if (!ctx.isCompleted) ctx.resume(false) }
                    .show()

                ctx.invokeOnCancellation { dialog.dismiss() }
            }
        }
    }

    init {
        binding.surface = surface

        binding.activityBarLayout.applyFrom(context)

        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        binding.saveView.setOnClickListener {
            requests.trySend(Request.Save)
        }

        if (isNew) {
            binding.deleteView.visibility = View.GONE
        } else {
            binding.deleteView.setOnClickListener {
                requests.trySend(Request.Delete)
            }
        }

        val text = object : NullableTextAdapter<String> {
            override fun from(value: String): String = value
            override fun to(text: String?): String = text?.trim() ?: ""
        }

        val port = object : NullableTextAdapter<Int> {
            override fun from(value: Int): String = if (value > 0) value.toString() else ""
            override fun to(text: String?): Int =
                text?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 0
        }

        val password = object : NullableTextAdapter<String> {
            override fun from(value: String): String = if (value.isEmpty()) "" else PASSWORD_MASK
            override fun to(text: String?): String = when (text) {
                null -> ""
                PASSWORD_MASK -> draft.password // unchanged
                else -> text
            }
        }

        val screen = preferenceScreen(context) {
            val httpsOnly = mutableListOf<Preference>()
            val socks5Only = mutableListOf<Preference>()

            fun applyType(type: LandingProxyType) {
                httpsOnly.forEach {
                    it.view.visibility =
                        if (type == LandingProxyType.Https) View.VISIBLE else View.GONE
                }
                socks5Only.forEach {
                    it.view.visibility =
                        if (type == LandingProxyType.Socks5) View.VISIBLE else View.GONE
                }
            }

            editableText(
                value = draft::name,
                adapter = text,
                title = R.string.name,
                empty = R.string.landing_not_set,
            )

            category(R.string.landing_server_category)

            selectableList(
                value = draft::type,
                values = LandingProxyType.values(),
                valuesText = arrayOf(
                    R.string.landing_type_http,
                    R.string.landing_type_https,
                    R.string.landing_type_socks5,
                ),
                title = R.string.landing_type,
            ) {
                listener = OnChangedListener {
                    applyType(draft.type)
                }
            }

            editableText(
                value = draft::server,
                adapter = text,
                title = R.string.landing_server,
                empty = R.string.landing_not_set,
            )

            editableText(
                value = draft::port,
                adapter = port,
                title = R.string.landing_port,
                empty = R.string.landing_not_set,
            )

            editableText(
                value = draft::username,
                adapter = text,
                title = R.string.landing_username,
                empty = R.string.landing_auth_none,
            )

            editableText(
                value = draft::password,
                adapter = password,
                title = R.string.landing_password,
                empty = R.string.landing_auth_none,
            )

            switch(
                value = draft::skipCertVerify,
                title = R.string.landing_skip_cert_verify,
                summary = R.string.landing_skip_cert_verify_summary,
                configure = httpsOnly::add,
            )

            editableText(
                value = draft::sni,
                adapter = text,
                title = R.string.landing_sni,
                empty = R.string.landing_sni_default,
                configure = httpsOnly::add,
            )

            switch(
                value = draft::udp,
                title = R.string.landing_udp,
                configure = socks5Only::add,
            )

            launch(Dispatchers.Main) {
                applyType(draft.type)
            }
        }

        binding.content.addView(screen.root)
    }

    companion object {
        private const val PASSWORD_MASK = "••••••••"
    }
}
