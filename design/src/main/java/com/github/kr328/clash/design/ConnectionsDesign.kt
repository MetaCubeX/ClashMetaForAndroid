package com.github.kr328.clash.design

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.getSystemService
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.model.Connection
import com.github.kr328.clash.core.model.ConnectionsSnapshot
import com.github.kr328.clash.design.databinding.DesignSearchableListBinding
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.util.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal fun DesignSearchableListBinding.bindSearchableChrome(
    context: Context, design: Design<*>, adapter: RecyclerView.Adapter<*>,
    actionIcon: Int, actionDesc: Int, onAction: () -> Unit, onQuery: (String) -> Unit,
) {
    self = design
    activityBarLayout.applyFrom(context)
    recyclerList.applyLinearAdapter(context, adapter)
    recyclerList.bindAppBarElevation(activityBarLayout)
    activityBarLayout.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        if (recyclerList.paddingTop != v.height) recyclerList.setPaddingRelative(0, v.height, 0, recyclerList.paddingBottom)
    }
    actionView.setImageResource(actionIcon)
    actionView.contentDescription = context.getString(actionDesc)
    actionView.setOnClickListener { onAction() }
    searchView.setOnClickListener {
        val show = searchInput.visibility != View.VISIBLE
        searchInput.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) searchInput.setText("") else searchInput.requestFocus()
    }
    searchInput.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = onQuery(s?.toString()?.trim().orEmpty())
    })
}

class ConnectionsDesign(context: Context) : Design<ConnectionsDesign.Request>(context) {
    sealed class Request {
        data class Close(val id: String) : Request()
        object CloseAll : Request()
    }
    private data class Row(val conn: Connection, val upSpeed: Long, val downSpeed: Long)

    private val binding = DesignSearchableListBinding.inflate(context.layoutInflater, context.root, false)
    private val primaryColor = context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)
    private val mutedColor = context.resolveThemedColor(android.R.attr.textColorSecondary)
    private val adapter = ConnectionAdapter()
    private var allRows: List<Row> = emptyList()
    private var prevBytes: Map<String, Pair<Long, Long>> = emptyMap()
    private var prevSampleMs = 0L
    private var lastSnapshot = ConnectionsSnapshot()
    private var query = ""

    override val root: View get() = binding.root

    init {
        binding.recyclerList.itemAnimator = null
        binding.bindSearchableChrome(
            context, this, adapter, R.drawable.ic_baseline_clear_all, R.string.close_all_connections,
            onAction = {
                MaterialAlertDialogBuilder(context).setTitle(R.string.close_all_connections)
                    .setMessage(R.string.close_all_connections_confirm)
                    .setPositiveButton(R.string.ok) { _, _ -> requests.trySend(Request.CloseAll) }
                    .setNegativeButton(R.string.cancel, null).show()
            },
            onQuery = { query = it; launch { applyFilter() } },
        )
    }

    suspend fun patchSnapshot(snapshot: ConnectionsSnapshot) {
        val nowMs = SystemClock.elapsedRealtime()
        val dtMs = if (prevSampleMs > 0L) (nowMs - prevSampleMs).coerceAtLeast(100L) else 0L
        allRows = withContext(Dispatchers.Default) {
            snapshot.connections.map { c ->
                val p = prevBytes[c.id]
                Row(
                    c,
                    if (p != null && dtMs > 0L) ((c.upload - p.first).coerceAtLeast(0L) * 1000L / dtMs) else 0L,
                    if (p != null && dtMs > 0L) ((c.download - p.second).coerceAtLeast(0L) * 1000L / dtMs) else 0L,
                )
            }
        }
        prevBytes = snapshot.connections.associate { it.id to (it.upload to it.download) }
        prevSampleMs = nowMs; lastSnapshot = snapshot
        applyFilter()
    }

    private suspend fun applyFilter() {
        val q = query
        val filtered = withContext(Dispatchers.Default) {
            if (q.isEmpty()) allRows else allRows.filter { (c, _, _) ->
                c.host.contains(q, true) || c.source.contains(q, true) || c.rule.contains(q, true) ||
                    c.rulePayload.contains(q, true) || c.process.contains(q, true) ||
                    c.type.contains(q, true) || c.chains.any { it.contains(q, true) }
            }
        }
        val upNow = allRows.sumOf { it.upSpeed }; val downNow = allRows.sumOf { it.downSpeed }
        adapter.patchDataSet(adapter::items, filtered, detectMove = false) { it.conn.id }
        withContext(Dispatchers.Main) {
            binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            binding.summaryView.visibility = View.VISIBLE
            binding.summaryView.text = context.getString(
                R.string.format_connections_summary, filtered.size, "${formatBytes(downNow)}/s",
                "${formatBytes(upNow)}/s", formatBytes(lastSnapshot.downloadTotal), formatBytes(lastSnapshot.uploadTotal),
            )
        }
    }

    private fun showDetail(c: Connection) {
        val chain = c.chains.joinToString(" → ")
        val rule = if (c.rulePayload.isEmpty()) c.rule else "${c.rule} (${c.rulePayload})"
        val age = if (c.startMs > 0L) ((System.currentTimeMillis() - c.startMs) / 1000L).coerceAtLeast(0L) else 0L
        val detail = listOfNotNull(
            "${context.getString(R.string.connection_host)}: ${c.host}",
            "${context.getString(R.string.connection_source)}: ${c.source}",
            "${context.getString(R.string.connection_type)}: ${c.network.uppercase(Locale.ROOT)} / ${c.type}",
            chain.takeIf { it.isNotEmpty() }?.let { "${context.getString(R.string.connection_chain)}: $it" },
            rule.takeIf { it.isNotEmpty() }?.let { "${context.getString(R.string.rules)}: $it" },
            c.process.takeIf { it.isNotEmpty() }?.let { "${context.getString(R.string.connection_process)}: $it" },
            "${context.getString(R.string.connection_traffic)}: ↓ ${formatBytes(c.download)}  ↑ ${formatBytes(c.upload)} (${age / 60}m ${age % 60}s)",
        ).joinToString("\n")
        MaterialAlertDialogBuilder(context).setTitle(R.string.connection_detail).setMessage(detail)
            .setNeutralButton(R.string.copy) { _, _ ->
                context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("connection", detail))
                launch { showToast(R.string.copied, ToastDuration.Short) }
            }
            .setNegativeButton(R.string.close) { _, _ -> requests.trySend(Request.Close(c.id)) }
            .setPositiveButton(R.string.ok, null).show()
    }

    private inner class ConnectionAdapter : RecyclerView.Adapter<ConnectionAdapter.Holder>() {
        var items: List<Row> = emptyList()
        inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val host: TextView = v.findViewById(R.id.host_view); val meta: TextView = v.findViewById(R.id.meta_view)
            val chain: TextView = v.findViewById(R.id.chain_view); val traffic: TextView = v.findViewById(R.id.traffic_view)
            val speed: TextView = v.findViewById(R.id.speed_view); val close: ImageView = v.findViewById(R.id.close_view)
        }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            Holder(LayoutInflater.from(p.context).inflate(R.layout.adapter_connection, p, false))
        override fun getItemCount() = items.size
        @SuppressLint("SetTextI18n")
        override fun onBindViewHolder(h: Holder, pos: Int) {
            val (c, up, down) = items[pos]
            h.host.text = c.host.ifEmpty { c.source }
            val ruleText = if (c.rulePayload.isEmpty()) c.rule else "${c.rule}(${c.rulePayload})"
            h.meta.text = listOf(c.network.uppercase(Locale.ROOT), c.type, ruleText, c.process).filter { it.isNotEmpty() }.joinToString(" · ")
            h.chain.text = c.chains.joinToString(" → ")
            h.chain.visibility = if (c.chains.isEmpty()) View.GONE else View.VISIBLE
            h.traffic.text = context.getString(R.string.format_connection_used, formatBytes(c.download), formatBytes(c.upload))
            h.speed.text = "↓ ${formatBytes(down)}/s  ↑ ${formatBytes(up)}/s"
            h.speed.setTextColor(if (up > 0L || down > 0L) primaryColor else mutedColor)
            h.itemView.setOnClickListener { showDetail(c) }
            h.close.setOnClickListener { requests.trySend(Request.Close(c.id)) }
        }
    }

    companion object {
        private fun formatBytes(b: Long): String = when {
            b >= 1073741824L -> String.format(Locale.US, "%.2f GiB", b / 1073741824.0)
            b >= 1048576L -> String.format(Locale.US, "%.2f MiB", b / 1048576.0)
            b >= 1024L -> String.format(Locale.US, "%.1f KiB", b / 1024.0)
            else -> "$b B"
        }
    }
}
