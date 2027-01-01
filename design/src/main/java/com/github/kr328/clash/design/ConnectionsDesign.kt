package com.github.kr328.clash.design

import android.content.*
import android.content.res.ColorStateList
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.getSystemService
import androidx.core.view.children
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.*
import com.github.kr328.clash.core.model.*
import com.github.kr328.clash.design.adapter.*
import com.github.kr328.clash.design.databinding.*
import com.github.kr328.clash.design.dialog.AppBottomSheetDialog
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.util.*
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.*
import java.util.Date

class ConnectionsDesign(context: Context) : Design<ConnectionsDesign.Request>(context) {
    sealed class Request {
        object Refresh : Request()
        data class CloseOne(val id: String) : Request()
        object CloseAll : Request()
    }

    private val binding = DesignConnectionsBinding.inflate(context.layoutInflater, context.root, false)
    override val root: View get() = binding.root

    private val palette = ConnectionPalette(context)
    private val liveStatusPillDrawable = palette.roundedRect(0, radiusDp = 12f)
    private val activeDialogs = LinkedHashSet<AlertDialog>()
    private var activeDetailSheet: DetailSheetHolder? = null
    private var cleanedUp = false
    private var allRows: List<ConnectionRow> = emptyList()
    private var visibleCount = 0; private var query = ""; private var searchVisible = false
    private var animationsActive = true; private var prevSnapshot: SnapshotPrev? = null
    private var snapshotGeneration = 0L; private var filterGeneration = 0L; private var filterJob: Job? = null
    private var isUserScrolling = false; private var pendingScrollUpdate: PendingListUpdate? = null

    @Volatile
    var autoRefresh: Boolean = true
        private set

    private val adapter = ConnectionAdapter(context, palette, ::showDetailSheet) { requests.trySend(Request.CloseOne(it.id)) }
    private val footerDownValue: TextView; private val footerUpValue: TextView; private val footerMemValue: TextView

    init {
        binding.apply {
            self = this@ConnectionsDesign
            activityBarLayout.applyFrom(context)
            pageRoot.setBackgroundColor(palette.pageCanvas); activityBarLayout.setBackgroundColor(palette.pageCanvas)
            searchInput.background = palette.roundedRect(palette.cardBg, palette.cardStroke, 12f)
            telemetryCard.background = palette.roundedRect(palette.cardBg, palette.cardStroke, 16f)
            telemetryCard.elevation = if (palette.isDark) 0f else palette.density
            liveStatusPill.background = liveStatusPillDrawable
            styleHeaderPill(speedDownView, palette.download, "↓"); styleHeaderPill(speedUpView, palette.upload, "↑")
            telemetryFooterDivider.setBackgroundColor(palette.hairline)
            footerDownValue = telemetryFooter.addStatColumn(palette, R.string.connection_download, false)
            footerUpValue = telemetryFooter.addStatColumn(palette, R.string.connection_upload, true)
            footerMemValue = telemetryFooter.addStatColumn(palette, R.string.connection_core_memory, true)
            recyclerView.setupFastList(adapter, activityBarLayout, DefaultItemAnimator().apply {
                supportsChangeAnimations = false; addDuration = 220L; removeDuration = 180L; moveDuration = 200L
            })
            recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                    val scrolling = newState != RecyclerView.SCROLL_STATE_IDLE
                    if (isUserScrolling == scrolling) return
                    isUserScrolling = scrolling
                    if (!scrolling && !cleanedUp) {
                        val p = pendingScrollUpdate ?: return; pendingScrollUpdate = null
                        if (adapter.items === p.oldItems) commitListUpdate(p.newItems, p.diffResult) else applyFilter()
                    }
                }
            })
            searchInput.doAfterTextChanged {
                val next = it?.toString()?.trim().orEmpty()
                if (next != query) { query = next; applyFilter() }
            }
            refreshToggleView.alpha = if (autoRefresh) 1.0f else 0.4f
        }
        updateLiveIndicator(); renderTotals(ConnectionSnapshot()); doOnDestroyMain(::cleanup)
    }

    private fun styleHeaderPill(v: TextView, color: Int, arrow: String) {
        v.background = palette.roundedRect(palette.alpha(color, 36, 22), radiusDp = 10f)
        v.setTextColor(color); v.text = "$arrow ${formatByteSpeed(0L)}"
    }

    private fun stopAnimations() {
        binding.sparklineView.cancelAnimations(); binding.recyclerView.itemAnimator?.endAnimations()
        binding.recyclerView.children.forEach { (binding.recyclerView.getChildViewHolder(it) as? ConnectionAdapter.Holder)?.cancelAnimators() }
        activeDetailSheet?.cancelAnimators()
    }

    private fun cleanup() {
        if (cleanedUp) return; cleanedUp = true
        filterJob?.cancel(); filterJob = null; pendingScrollUpdate = null
        binding.searchInput.animate().cancel(); binding.refreshToggleView.animate().cancel()
        stopAnimations()
        activeDetailSheet?.dialog?.dismiss(); activeDetailSheet = null
        activeDialogs.toList().forEach { it.dismiss() }; activeDialogs.clear()
        allRows = emptyList(); prevSnapshot = null; binding.recyclerView.adapter = null; adapter.clear()
    }

    suspend fun patchSnapshot(snapshot: ConnectionSnapshot) {
        val state = withContext(Dispatchers.Main.immediate) {
            if (cleanedUp) return@withContext null
            filterJob?.cancel(); filterJob = null
            SnapshotInput(
                ++snapshotGeneration, ++filterGeneration, SystemClock.elapsedRealtime(),
                prevSnapshot, query, adapter.items, activeDetailSheet?.takeIf { !it.closed }?.connectionId,
            )
        } ?: return
        val computed = withContext(Dispatchers.Default) {
            val prev = state.prev
            val reset = prev != null && (snapshot.uploadTotal < prev.upTotal || snapshot.downloadTotal < prev.downTotal)
            val eff = if (reset) null else prev
            val dt = eff?.let { (state.nowMs - it.timeMs).coerceAtLeast(100L) } ?: 0L
            fun rate(delta: Long, win: Long) = (delta.coerceAtLeast(0L) * 1000L) / win
            fun connRate(cur: Long, prevVal: Long?) = when {
                eff != null && prevVal != null -> rate(cur - prevVal, dt)
                eff != null -> rate(cur, dt.coerceAtLeast(500L))
                else -> 0L
            }
            val gUp = if (eff != null) rate(snapshot.uploadTotal - eff.upTotal, dt) else 0L
            val gDown = if (eff != null) rate(snapshot.downloadTotal - eff.downTotal, dt) else 0L
            val conns = snapshot.connections
            val rows = ArrayList<ConnectionRow>(conns.size); val stats = HashMap<String, LongArray>(conns.size)
            var detailRow: ConnectionRow? = null
            for (item in conns) {
                val p = eff?.stats?.get(item.id); stats[item.id] = longArrayOf(item.upload, item.download)
                val row = ConnectionRow(item, connRate(item.upload, p?.get(0)), connRate(item.download, p?.get(1)))
                rows.add(row)
                if (item.id == state.detailId) detailRow = row
            }
            val filtered = filterRows(rows, state.query)
            SnapshotComputation(reset, gUp, gDown, rows, detailRow, stats, filtered, ConnectionAdapter.calculateDiff(state.oldDisplayed, filtered))
        }
        withContext(Dispatchers.Main.immediate) {
            if (cleanedUp || state.sGen != snapshotGeneration) return@withContext
            if (computed.counterReset) binding.sparklineView.reset()
            prevSnapshot = SnapshotPrev(state.nowMs, snapshot.uploadTotal, snapshot.downloadTotal, computed.nextStats)
            allRows = computed.rows
            binding.speedDownView.text = "↓ ${formatByteSpeed(computed.globalDownSpeed)}"
            binding.speedUpView.text = "↑ ${formatByteSpeed(computed.globalUpSpeed)}"
            binding.sparklineView.push(computed.globalDownSpeed, computed.globalUpSpeed)
            renderTotals(snapshot)
            activeDetailSheet?.takeIf { !it.closed }?.let { d ->
                val target = if (d.connectionId == state.detailId) computed.detailRow else computed.rows.find { it.item.id == d.connectionId }
                target?.let(d::updateLive) ?: d.markClosed()
            }
            if (state.fGen == filterGeneration) dispatchFilteredList(state.oldDisplayed, computed.filtered, computed.diffResult) else applyFilter()
        }
    }

    fun setAnimationsActive(active: Boolean) { if (animationsActive != active) { animationsActive = active; if (!active) stopAnimations() } }
    fun reEnableDetailClose(connectionId: String) {
        activeDetailSheet?.takeIf { it.connectionId == connectionId && !it.closed }?.binding?.detailCloseButton?.apply { isEnabled = true; alpha = 1f }
    }
    fun markDetailClosed(connectionId: String) { activeDetailSheet?.takeIf { it.connectionId == connectionId }?.markClosed() }

    suspend fun showCloseFeedback(connectionId: String, resId: Int) = withContext(Dispatchers.Main.immediate) {
        if (cleanedUp) return@withContext
        detailSnackbarAnchor(connectionId)?.let { Snackbar.make(it, resId, Snackbar.LENGTH_SHORT).show() } ?: showToast(resId, ToastDuration.Short)
    }

    suspend fun showCloseError(connectionId: String, exception: Exception) = withContext(Dispatchers.Main.immediate) {
        if (cleanedUp) return@withContext
        val msg = exception.message ?: "Unknown"
        val anchor = detailSnackbarAnchor(connectionId)
        if (anchor != null) {
            Snackbar.make(anchor, msg, Snackbar.LENGTH_LONG).setAction(R.string.detail) {
                activeDialogs.toList().forEach { d -> d.dismiss() }
                showTrackedDialog(MaterialAlertDialogBuilder(it.context).setTitle(R.string.error).setMessage(msg).setCancelable(true).setPositiveButton(R.string.ok, null))
            }.show()
        } else showExceptionToast(msg)
    }

    fun toggleSearch() {
        searchVisible = !searchVisible
        binding.searchInput.setSearchVisible(searchVisible, animated = true)
    }

    fun toggleAutoRefresh() {
        autoRefresh = !autoRefresh
        binding.refreshToggleView.animate().cancel()
        binding.refreshToggleView.animate().alpha(if (autoRefresh) 1.0f else 0.4f).setDuration(160L).setInterpolator(DecelerateInterpolator()).start()
        updateLiveIndicator()
        if (autoRefresh) requests.trySend(Request.Refresh)
    }

    fun requestCloseAll() {
        if (activeDialogs.any { it.isShowing }) return
        showTrackedDialog(
            MaterialAlertDialogBuilder(context).setTitle(R.string.close_all_connections).setMessage(R.string.close_all_connections_confirm)
                .setPositiveButton(R.string.ok) { _, _ -> requests.trySend(Request.CloseAll) }.setNegativeButton(R.string.cancel, null)
        )
    }

    private fun showTrackedDialog(builder: MaterialAlertDialogBuilder) {
        if (cleanedUp || !context.isActivityAlive) return
        val d = builder.create(); d.setOnDismissListener { activeDialogs.remove(d) }; activeDialogs.add(d); d.show()
    }

    private fun detailSnackbarAnchor(id: String) =
        activeDetailSheet?.takeIf { it.connectionId == id && it.dialog.isShowing && it.binding.root.isAttachedToWindow }?.binding?.root

    private fun updateLivePillText() {
        val status = context.getString(if (autoRefresh) R.string.connections_live else R.string.connections_paused)
        binding.liveStatusPill.text = "$status · ${context.getString(R.string.connections_active_count, visibleCount)}"
    }

    private fun updateLiveIndicator() {
        updateLivePillText(); palette.styleStatusPill(liveStatusPillDrawable, binding.liveStatusPill, autoRefresh)
        binding.liveStatusPill.alpha = 1f; binding.sparklineView.setPaused(!autoRefresh)
    }

    private fun filterRows(rows: List<ConnectionRow>, q: String) = if (q.isEmpty()) rows else rows.filter { (i) ->
        i.host.contains(q, true) || i.destinationIP.contains(q, true) || i.process.contains(q, true) ||
            i.rule.contains(q, true) || i.rulePayload.contains(q, true) || i.chains.any { it.contains(q, true) }
    }

    private fun applyFilter() {
        if (cleanedUp) return
        val gen = ++filterGeneration; filterJob?.cancel()
        val src = allRows; val q = query; val old = adapter.items
        filterJob = launch(Dispatchers.Default) {
            val filtered = filterRows(src, q); val diff = ConnectionAdapter.calculateDiff(old, filtered)
            withContext(Dispatchers.Main.immediate) { if (!cleanedUp && gen == filterGeneration) dispatchFilteredList(old, filtered, diff) }
        }
    }

    private fun dispatchFilteredList(old: List<ConnectionRow>, filtered: List<ConnectionRow>, diff: DiffUtil.DiffResult) {
        if (adapter.items !== old) applyFilter()
        else if (isUserScrolling) pendingScrollUpdate = PendingListUpdate(old, filtered, diff)
        else commitListUpdate(filtered, diff)
    }

    private fun commitListUpdate(filtered: List<ConnectionRow>, diff: DiffUtil.DiffResult) {
        pendingScrollUpdate = null; adapter.applyDiff(filtered, diff)
        binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        visibleCount = filtered.size; updateLivePillText()
    }

    private fun renderTotals(s: ConnectionSnapshot) {
        footerDownValue.text = formatByteSize(s.downloadTotal); footerUpValue.text = formatByteSize(s.uploadTotal); footerMemValue.text = formatByteSize(s.memory)
    }

    private fun showDetailSheet(row: ConnectionRow) {
        if (cleanedUp || !context.isActivityAlive || activeDetailSheet?.dialog?.isShowing == true || activeDialogs.any { it.isShowing }) return
        val dialog = AppBottomSheetDialog(context)
        val sheetBinding = DialogConnectionDetailBinding.inflate(dialog.layoutInflater)
        dialog.setContentView(sheetBinding.root)
        val holder = DetailSheetHolder(row.item.id, dialog, sheetBinding, row)
        dialog.setOnDismissListener { holder.cancelAnimators(); if (activeDetailSheet === holder) activeDetailSheet = null }
        activeDetailSheet = holder; dialog.show()
    }

    private fun copyValue(label: String, value: String, anchor: View?) {
        if (value.isEmpty()) return
        context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText(label, value))
        if (anchor != null && anchor.isAttachedToWindow) Snackbar.make(anchor, R.string.copied, Snackbar.LENGTH_SHORT).show()
        else launch { showToast(R.string.copied, ToastDuration.Short) }
    }

    private fun formatAllDetails(item: ConnectionItem) = buildString {
        for (f in DETAIL_FIELDS) { val v = f.valueOf(context, item); if (f.alwaysShow || v.isNotEmpty()) appendLine("${f.exportLabel}: $v") }
        append("Traffic: ↓ ${formatByteSize(item.download)} / ↑ ${formatByteSize(item.upload)}")
    }.trimEnd()

    private fun MaterialButton.tint(bg: Int, fg: Int) {
        backgroundTintList = ColorStateList.valueOf(bg); setTextColor(fg)
        rippleColor = ColorStateList.valueOf(palette.alpha(fg, 44, 30))
    }

    private inner class DetailSheetHolder(
        val connectionId: String, val dialog: AppBottomSheetDialog, val binding: DialogConnectionDetailBinding, initialRow: ConnectionRow,
    ) {
        var lastItem = initialRow.item; private set
        var closed = false; private set
        private var lastDuration = ""
        private val protoBg = palette.roundedRect(0, radiusDp = 10f)
        private val statusBg = palette.roundedRect(0, radiusDp = 12f)
        private val downMetric = binding.detailMetricsRow.addLiveMetricColumn(palette, "↓ ${context.getString(R.string.connection_download)}", palette.download, false)
        private val upMetric = binding.detailMetricsRow.addLiveMetricColumn(palette, "↑ ${context.getString(R.string.connection_upload)}", palette.upload, true)
        private val fieldRows = DETAIL_FIELDS.map { f ->
            binding.detailFieldsCard.addDetailRow(palette, f.labelRes, f.style) { copyValue(f.clipLabel, f.valueOf(context, lastItem), binding.root) }
        }

        init {
            binding.apply {
                detailProtocolChip.background = protoBg; detailStatusPill.background = statusBg
                palette.styleStatusPill(statusBg, detailStatusPill, true)
                detailMonitorCard.background = palette.roundedRect(palette.sheetInsetBg, palette.sheetInsetStroke, 16f)
                detailMonitorHDivider.setBackgroundColor(palette.hairline); detailActionsDivider.setBackgroundColor(palette.hairline)
                detailFieldsCard.background = palette.roundedRect(palette.sheetInsetBg, palette.sheetInsetStroke, 14f)
                detailFieldsCard.dividerDrawable = palette.insetHairline(14f)
                detailCopyTargetButton.tint(palette.tonalBtnBg, palette.tonalBtnText)
                detailCopyAllButton.tint(palette.tonalBtnBg, palette.tonalBtnText)
                detailCloseButton.tint(palette.dangerTonalBg, palette.danger)
                detailHeroTarget.setOnClickListener { copyValue("target", lastItem.displayTarget, root) }
                detailCopyTargetButton.setOnClickListener { copyValue("target", lastItem.displayTarget, root) }
                detailCopyAllButton.setOnClickListener { copyValue("connection", formatAllDetails(lastItem), root) }
                detailCloseButton.setOnClickListener {
                    if (!closed) { detailCloseButton.isEnabled = false; detailCloseButton.alpha = 0.42f; requests.trySend(Request.CloseOne(connectionId)) }
                }
            }
            bindStaticFields(initialRow.item); updateLive(initialRow)
        }

        private fun bindStaticFields(item: ConnectionItem) {
            val accent = palette.protocolAccent(item.network)
            binding.detailProtocolChip.text = formatProtocol(item); binding.detailProtocolChip.setTextColor(accent)
            protoBg.setColor(palette.alpha(accent, 38, 24)); binding.detailHeroTarget.text = item.displayTarget
            for (i in DETAIL_FIELDS.indices) {
                val f = DETAIL_FIELDS[i]; val v = f.valueOf(context, item); val (rowView, valView) = fieldRows[i]
                val show = f.alwaysShow || v.isNotEmpty()
                rowView.visibility = if (show) View.VISIBLE else View.GONE
                if (show) valView.text = v
            }
        }

        private fun renderStatusPill() {
            val s = context.getString(if (closed) R.string.connection_status_closed else R.string.connection_status_active)
            binding.detailStatusPill.text = if (lastDuration.isEmpty()) s else "$s · $lastDuration"
        }

        fun updateLive(row: ConnectionRow) {
            val item = row.item
            if (!item.hasSameMetadata(lastItem)) bindStaticFields(item)
            lastItem = item
            downMetric.first.text = formatByteSpeed(row.downSpeed); downMetric.second.text = context.getString(R.string.connection_total_prefix, formatByteSize(item.download))
            upMetric.first.text = formatByteSpeed(row.upSpeed); upMetric.second.text = context.getString(R.string.connection_total_prefix, formatByteSize(item.upload))
            lastDuration = if (item.start > 0L) formatDurationCompact(System.currentTimeMillis() - item.start) else ""
            renderStatusPill(); binding.detailSparklineView.push(row.downSpeed, row.upSpeed)
        }

        fun markClosed() {
            if (closed) return; closed = true
            palette.styleStatusPill(statusBg, binding.detailStatusPill, false); renderStatusPill()
            downMetric.first.text = formatByteSpeed(0L); upMetric.first.text = formatByteSpeed(0L)
            binding.detailSparklineView.push(0L, 0L); binding.detailSparklineView.setPaused(true)
            binding.detailCloseButton.isEnabled = false; binding.detailCloseButton.alpha = 0.42f
        }

        fun cancelAnimators() = binding.detailSparklineView.cancelAnimations()
    }

    private class SnapshotPrev(val timeMs: Long, val upTotal: Long, val downTotal: Long, val stats: Map<String, LongArray>)
    private class SnapshotInput(
        val sGen: Long, val fGen: Long, val nowMs: Long, val prev: SnapshotPrev?,
        val query: String, val oldDisplayed: List<ConnectionRow>, val detailId: String?,
    )
    private class SnapshotComputation(
        val counterReset: Boolean, val globalUpSpeed: Long, val globalDownSpeed: Long, val rows: List<ConnectionRow>,
        val detailRow: ConnectionRow?, val nextStats: Map<String, LongArray>, val filtered: List<ConnectionRow>, val diffResult: DiffUtil.DiffResult,
    )
    private class PendingListUpdate(val oldItems: List<ConnectionRow>, val newItems: List<ConnectionRow>, val diffResult: DiffUtil.DiffResult)
    private class DetailField(
        @StringRes val labelRes: Int, val clipLabel: String, val exportLabel: String,
        val style: Int = DETAIL_STYLE_NORMAL, val alwaysShow: Boolean = false, val valueOf: (Context, ConnectionItem) -> String,
    )

    companion object {
        private val DETAIL_FIELDS = listOf(
            DetailField(R.string.connection_field_target, "target", "Target", DETAIL_STYLE_MEDIUM, true) { _, i -> i.displayTarget },
            DetailField(R.string.connection_field_dest_ip, "dest_ip", "Dest IP") { _, i ->
                if (i.host.isNotBlank() && i.destinationIP.isNotEmpty() && i.destinationIP != i.host) formatHostPort(i.destinationIP, i.destinationPort) else ""
            },
            DetailField(R.string.connection_field_source, "source", "Source") { _, i -> if (i.sourceIP.isNotEmpty()) formatHostPort(i.sourceIP, i.sourcePort) else "" },
            DetailField(R.string.connection_field_type, "protocol", "Protocol", alwaysShow = true) { _, i -> formatProtocol(i) },
            DetailField(R.string.connection_field_process, "process", "Process") { _, i -> i.process },
            DetailField(R.string.connection_field_rule, "rule", "Rule", alwaysShow = true) { _, i -> i.displayRule },
            DetailField(R.string.connection_field_chain, "chain", "Chain", DETAIL_STYLE_ACCENT) { _, i -> if (i.chains.isNotEmpty()) i.displayChain else "" },
            DetailField(R.string.connection_field_id, "id", "ID", DETAIL_STYLE_MONO) { _, i -> i.id },
            DetailField(R.string.connection_field_started, "started", "Started") { ctx, i -> if (i.start > 0L) Date(i.start).format(ctx) else "" },
        )
    }
}
