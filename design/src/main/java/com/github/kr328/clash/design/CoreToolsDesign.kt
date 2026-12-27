package com.github.kr328.clash.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.getSystemService
import com.github.kr328.clash.core.model.CoreMemoryInfo
import com.github.kr328.clash.core.model.DnsQueryResult
import com.github.kr328.clash.design.databinding.DesignCoreToolsBinding
import com.github.kr328.clash.design.preference.ClickablePreference
import com.github.kr328.clash.design.preference.category
import com.github.kr328.clash.design.preference.clickable
import com.github.kr328.clash.design.preference.preferenceScreen
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.formatByteSize
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CoreToolsDesign(context: Context) : Design<CoreToolsDesign.Request>(context) {
    sealed class Request {
        object RefreshMemory : Request()
        object ForceGc : Request()
        object FlushDns : Request()
        object FlushFakeIp : Request()
        object UpdateGeo : Request()
        object OpenRules : Request()
        data class QueryDns(val domain: String, val qType: String) : Request()
    }

    private val binding = DesignCoreToolsBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    private lateinit var memoryPref: ClickablePreference
    private var activeDialog: AlertDialog? = null
    private var lastDnsDomain: String = "www.google.com"
    private var lastDnsTypeIndex: Int = 0

    init {
        binding.self = this
        binding.activityBarLayout.applyFrom(context)
        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        val screen = preferenceScreen(context) {
            category(R.string.core_runtime_category)

            memoryPref = clickable(
                title = R.string.core_memory_title,
                icon = R.drawable.ic_baseline_sync,
            ) {
                summary = "…"
                clicked {
                    requests.trySend(Request.RefreshMemory)
                }
            }

            clickable(
                title = R.string.force_gc_title,
                summary = R.string.force_gc_summary,
                icon = R.drawable.ic_baseline_clear_all,
            ) {
                clicked {
                    requests.trySend(Request.ForceGc)
                }
            }

            category(R.string.core_cache_category)

            clickable(
                title = R.string.flush_dns_cache,
                summary = R.string.flush_dns_cache_summary,
                icon = R.drawable.ic_baseline_dns,
            ) {
                clicked {
                    requests.trySend(Request.FlushDns)
                }
            }

            clickable(
                title = R.string.flush_fakeip_cache,
                summary = R.string.flush_fakeip_cache_summary,
                icon = R.drawable.ic_baseline_replay,
            ) {
                clicked {
                    requests.trySend(Request.FlushFakeIp)
                }
            }

            clickable(
                title = R.string.update_geo_databases,
                summary = R.string.update_geo_databases_summary,
                icon = R.drawable.ic_baseline_cloud_download,
            ) {
                clicked {
                    requests.trySend(Request.UpdateGeo)
                }
            }

            category(R.string.core_diagnostics_category)

            clickable(
                title = R.string.rules,
                summary = R.string.rules_viewer_summary,
                icon = R.drawable.ic_baseline_domain,
            ) {
                clicked {
                    requests.trySend(Request.OpenRules)
                }
            }

            clickable(
                title = R.string.dns_query_title,
                summary = R.string.dns_query_summary,
                icon = R.drawable.ic_baseline_search,
            ) {
                clicked {
                    showDnsQueryDialog()
                }
            }
        }

        binding.content.addView(screen.root)

        registerCleanup {
            activeDialog?.dismiss()
            activeDialog = null
        }
    }

    fun requestRefresh() {
        requests.trySend(Request.RefreshMemory)
    }

    suspend fun patchMemory(info: CoreMemoryInfo) {
        withContext(Dispatchers.Main.immediate) {
            memoryPref.summary = context.getString(
                R.string.format_core_memory_summary,
                formatByteSize(info.inuse),
                formatByteSize(info.heapAlloc),
                formatByteSize(info.sys),
                info.goroutines,
            )
        }
    }

    private fun showDnsQueryDialog() {
        if (!isContextAlive || activeDialog?.isShowing == true) return

        val density = context.resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padV = (12 * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, 0)
        }

        val domainInput = EditText(context).apply {
            hint = context.getString(R.string.dns_query_domain_hint)
            setText(lastDnsDomain)
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
        }
        container.addView(domainInput)

        val typeLabel = TextView(context).apply {
            text = context.getString(R.string.dns_query_type)
            setPadding(0, padV, 0, (4 * density).toInt())
        }
        container.addView(typeLabel)

        val recordTypes = arrayOf("A", "AAAA", "CNAME", "TXT", "HTTPS", "MX", "NS")
        val typeSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                recordTypes
            )
            setSelection(lastDnsTypeIndex.coerceIn(0, recordTypes.lastIndex))
        }
        container.addView(typeSpinner)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.dns_query_title)
            .setView(container)
            .setPositiveButton(R.string.dns_query_run) { _, _ ->
                val domain = domainInput.text?.toString()?.trim().orEmpty()
                val idx = typeSpinner.selectedItemPosition.coerceIn(0, recordTypes.lastIndex)
                lastDnsTypeIndex = idx
                if (domain.isNotEmpty()) {
                    lastDnsDomain = domain
                    requests.trySend(Request.QueryDns(domain, recordTypes[idx]))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()

        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }
        activeDialog = dialog
    }

    suspend fun showDnsResult(domain: String, qType: String, result: DnsQueryResult) {
        withContext(Dispatchers.Main) {
            if (!isContextAlive) return@withContext
            activeDialog?.dismiss()

            val body = buildString {
                appendLine("$domain ($qType)")
                if (result.error.isNotEmpty()) {
                    append("Error: ${result.error}")
                } else {
                    appendLine("Status: ${result.rcode.ifEmpty { result.status.toString() }} (${result.status})")
                    if (result.answers.isEmpty()) {
                        append(context.getString(R.string.dns_query_empty))
                    } else {
                        result.answers.forEach { ans ->
                            appendLine("${ans.type} · TTL ${ans.ttl}s · ${ans.data}")
                        }
                    }
                }
            }.trimEnd()

            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(R.string.dns_query_title)
                .setMessage(body)
                .setNeutralButton(android.R.string.copy) { _, _ ->
                    val clip = ClipData.newPlainText("dns_query", body)
                    context.getSystemService<ClipboardManager>()?.setPrimaryClip(clip)
                    launch { showToast(R.string.copied, ToastDuration.Short) }
                }
                .setPositiveButton(R.string.ok, null)
                .show()

            dialog.setOnDismissListener {
                if (activeDialog === dialog) activeDialog = null
            }
            activeDialog = dialog
        }
    }
}
