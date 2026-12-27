package com.github.kr328.clash.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.core.content.getSystemService
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import com.github.kr328.clash.core.model.ConnectionItem
import com.github.kr328.clash.core.model.ConnectionSnapshot
import com.github.kr328.clash.design.adapter.ConnectionAdapter
import com.github.kr328.clash.design.databinding.DesignConnectionsBinding
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.util.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

class ConnectionsDesign(context: Context) : Design<ConnectionsDesign.Request>(context) {
    sealed class Request {
        object Refresh : Request()
        data class CloseOne(val id: String) : Request()
        object CloseAll : Request()
    }

    private val binding = DesignConnectionsBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    private var activeDialog: AlertDialog? = null
    private var lastSnapshot: ConnectionSnapshot = ConnectionSnapshot()
    private var query: String = ""

    @Volatile
    var autoRefresh: Boolean = true
        private set

    private val adapter = ConnectionAdapter(
        context = context,
        onClick = ::showDetailDialog,
        onClose = { item -> requests.trySend(Request.CloseOne(item.id)) }
    )

    init {
        binding.self = this
        binding.activityBarLayout.applyFrom(context)

        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@ConnectionsDesign.adapter
            itemAnimator = null
            setHasFixedSize(false)
            addItemDecoration(DividerItemDecoration(context, DividerItemDecoration.VERTICAL))
            bindAppBarElevation(binding.activityBarLayout)
        }

        binding.searchInput.doAfterTextChanged {
            query = it?.toString()?.trim().orEmpty()
            applyFilter()
        }

        updateRefreshIcon()
        renderSummary(lastSnapshot, 0)

        registerCleanup {
            activeDialog?.dismiss()
            activeDialog = null
        }
    }

    suspend fun patchSnapshot(snapshot: ConnectionSnapshot) {
        withContext(Dispatchers.Main.immediate) {
            lastSnapshot = snapshot
            applyFilter()
        }
    }

    fun toggleSearch() {
        val visible = binding.searchInput.visibility == View.VISIBLE
        if (visible) {
            binding.searchInput.setText("")
            binding.searchInput.visibility = View.GONE
        } else {
            binding.searchInput.visibility = View.VISIBLE
            binding.searchInput.requestFocus()
        }
    }

    fun toggleAutoRefresh() {
        autoRefresh = !autoRefresh
        updateRefreshIcon()
        if (autoRefresh) {
            requests.trySend(Request.Refresh)
        }
    }

    fun requestCloseAll() {
        if (!isContextAlive || activeDialog?.isShowing == true) return
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.close_all_connections)
            .setMessage(R.string.close_all_connections_confirm)
            .setPositiveButton(R.string.ok) { _, _ ->
                requests.trySend(Request.CloseAll)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }
        activeDialog = dialog
    }

    private fun updateRefreshIcon() {
        binding.refreshToggleView.alpha = if (autoRefresh) 1.0f else 0.4f
    }

    private fun applyFilter() {
        val q = query
        val filtered = if (q.isEmpty()) {
            lastSnapshot.connections
        } else {
            lastSnapshot.connections.filter { item ->
                item.host.contains(q, ignoreCase = true) ||
                    item.destinationIP.contains(q, ignoreCase = true) ||
                    item.process.contains(q, ignoreCase = true) ||
                    item.rule.contains(q, ignoreCase = true) ||
                    item.rulePayload.contains(q, ignoreCase = true) ||
                    item.chains.any { it.contains(q, ignoreCase = true) }
            }
        }

        adapter.submit(filtered)
        binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        renderSummary(lastSnapshot, filtered.size)
    }

    private fun renderSummary(snapshot: ConnectionSnapshot, visibleCount: Int) {
        binding.summaryView.text = context.getString(
            R.string.format_connections_summary,
            visibleCount,
            formatByteSize(snapshot.uploadTotal),
            formatByteSize(snapshot.downloadTotal),
            formatByteSize(snapshot.memory),
        )
    }

    private fun showDetailDialog(item: ConnectionItem) {
        if (!isContextAlive || activeDialog?.isShowing == true) return

        val details = buildString {
            appendLine("Target: ${item.displayTarget}")
            if (item.destinationIP.isNotEmpty() && item.destinationIP != item.host) {
                appendLine("Dest IP: ${item.destinationIP}:${item.destinationPort}")
            }
            if (item.sourceIP.isNotEmpty()) {
                appendLine("Source: ${item.sourceIP}:${item.sourcePort}")
            }
            appendLine("Type: ${item.network.uppercase()} / ${item.type}")
            if (item.process.isNotEmpty()) {
                appendLine("Process: ${item.process}")
            }
            appendLine("Rule: ${item.displayRule}")
            if (item.chains.isNotEmpty()) {
                appendLine("Chain: ${item.displayChain}")
            }
            appendLine("Traffic: ↑ ${formatByteSize(item.upload)} / ↓ ${formatByteSize(item.download)}")
            if (item.start > 0L) {
                append("Started: ${Date(item.start).format(context)}")
            }
        }.trimEnd()

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.connection_detail_title)
            .setMessage(details)
            .setPositiveButton(R.string.close_connection) { _, _ ->
                requests.trySend(Request.CloseOne(item.id))
            }
            .setNeutralButton(android.R.string.copy) { _, _ ->
                val clip = ClipData.newPlainText("connection", item.displayTarget)
                context.getSystemService<ClipboardManager>()?.setPrimaryClip(clip)
                launch { showToast(R.string.copied, ToastDuration.Short) }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }
        activeDialog = dialog
    }
}
