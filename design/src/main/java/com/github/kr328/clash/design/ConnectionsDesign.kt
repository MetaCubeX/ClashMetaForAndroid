package com.github.kr328.clash.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.app.AlertDialog
import androidx.core.content.getSystemService
import androidx.core.graphics.ColorUtils
import androidx.core.view.children
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.model.ConnectionItem
import com.github.kr328.clash.core.model.ConnectionSnapshot
import com.github.kr328.clash.design.adapter.ConnectionAdapter
import com.github.kr328.clash.design.adapter.ConnectionRow
import com.github.kr328.clash.design.databinding.DesignConnectionsBinding
import com.github.kr328.clash.design.databinding.DialogConnectionDetailBinding
import com.github.kr328.clash.design.dialog.AppBottomSheetDialog
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.util.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale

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

    private val density = context.resources.displayMetrics.density
    private val colorSurface = context.resolveThemedColor(com.google.android.material.R.attr.colorSurface)
    private val isDarkSurface = ColorUtils.calculateLuminance(colorSurface) < 0.5

    // Cohesive CMFA Sapphire-Blue & Indigo-Violet palette (zero green).
    private val downloadColor = if (isDarkSurface) 0xFF60A5FA.toInt() else 0xFF2563EB.toInt()
    private val uploadColor = if (isDarkSurface) 0xFFA78BFA.toInt() else 0xFF6366F1.toInt()
    private val pageCanvasColor = if (isDarkSurface) 0xFF121212.toInt() else 0xFFF3F6FA.toInt()
    private val cardBgColor = if (isDarkSurface) 0xFF1C212B.toInt() else 0xFFFFFFFF.toInt()
    private val cardStrokeColor = if (isDarkSurface) 0xFF2B3342.toInt() else 0xFFE3E8F0.toInt()
    private val sheetInsetBgColor = if (isDarkSurface) 0xFF252B37.toInt() else 0xFFF6F8FC.toInt()
    private val sheetInsetStrokeColor = if (isDarkSurface) 0xFF323B4D.toInt() else 0xFFE5EAF2.toInt()
    private val innerHairlineColor = if (isDarkSurface) 0xFF2A3241.toInt() else 0xFFE8EDF5.toInt()
    private val mutedTextColor = if (isDarkSurface) 0xFF94A3B8.toInt() else 0xFF64748B.toInt()
    private val mutedPillBgColor = if (isDarkSurface) 0xFF262E3D.toInt() else 0xFFEEF2F7.toInt()
    private val tonalBtnBgColor = if (isDarkSurface) 0xFF252D3D.toInt() else 0xFFEEF2F8.toInt()
    private val tonalBtnTextColor = if (isDarkSurface) 0xFFD6E2F5.toInt() else 0xFF1E3A5F.toInt()
    private val dangerColor = if (isDarkSurface) 0xFFF87171.toInt() else 0xFFDC2626.toInt()
    private val dangerTonalBgColor = ColorUtils.setAlphaComponent(dangerColor, if (isDarkSurface) 38 else 28)

    private val liveStatusPillDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = density * 12f
    }

    private var activeConfirmDialog: AlertDialog? = null
    private var activeDetailSheet: DetailSheetHolder? = null

    private var allRows: List<ConnectionRow> = emptyList()
    private var visibleCount: Int = 0
    private var query: String = ""
    private var searchVisible: Boolean = false
    private var animationsActive: Boolean = true

    private var hasInitialSnapshot: Boolean = false
    private var prevSnapshotTimeMs: Long = 0L
    private var prevUploadTotal: Long = 0L
    private var prevDownloadTotal: Long = 0L
    private var prevConnStats: Map<String, LongArray> = emptyMap()

    private var snapshotGeneration: Long = 0L
    private var filterGeneration: Long = 0L
    private var filterJob: Job? = null
    private var isUserScrolling: Boolean = false
    private var pendingScrollUpdate: PendingListUpdate? = null

    @Volatile
    var autoRefresh: Boolean = true
        private set

    private val adapter = ConnectionAdapter(
        context = context,
        onClick = ::showDetailSheet,
        onClose = { item -> requests.trySend(Request.CloseOne(item.id)) }
    )

    init {
        binding.self = this
        binding.activityBarLayout.applyFrom(context)

        binding.pageRoot.setBackgroundColor(pageCanvasColor)
        binding.activityBarLayout.setBackgroundColor(pageCanvasColor)

        binding.searchCard.background = makeRoundedCard(cardBgColor, cardStrokeColor, 12f)

        binding.telemetryCard.background = makeRoundedCard(cardBgColor, cardStrokeColor, 16f)
        binding.telemetryCard.elevation = if (isDarkSurface) 0f else density * 1f

        binding.liveStatusPill.background = liveStatusPillDrawable

        binding.speedDownView.background = makeRoundedCard(
            bgColor = ColorUtils.setAlphaComponent(downloadColor, if (isDarkSurface) 36 else 22),
            strokeColor = Color.TRANSPARENT,
            radiusDp = 10f,
        )
        binding.speedDownView.setTextColor(downloadColor)
        binding.speedDownView.text = "↓ ${formatByteSpeed(0L)}"

        binding.speedUpView.background = makeRoundedCard(
            bgColor = ColorUtils.setAlphaComponent(uploadColor, if (isDarkSurface) 36 else 22),
            strokeColor = Color.TRANSPARENT,
            radiusDp = 10f,
        )
        binding.speedUpView.setTextColor(uploadColor)
        binding.speedUpView.text = "↑ ${formatByteSpeed(0L)}"

        binding.telemetryFooterDivider.setBackgroundColor(innerHairlineColor)
        binding.footerSep1.setBackgroundColor(innerHairlineColor)
        binding.footerSep2.setBackgroundColor(innerHairlineColor)
        binding.footerDownLabel.setTextColor(mutedTextColor)
        binding.footerUpLabel.setTextColor(mutedTextColor)
        binding.footerMemLabel.setTextColor(mutedTextColor)

        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@ConnectionsDesign.adapter
            itemAnimator = DefaultItemAnimator().apply {
                supportsChangeAnimations = false
                addDuration = 220L
                removeDuration = 180L
                moveDuration = 200L
            }
            setHasFixedSize(true)
            setItemViewCacheSize(8)
            recycledViewPool.setMaxRecycledViews(0, 16)
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    val scrolling = newState != RecyclerView.SCROLL_STATE_IDLE
                    if (isUserScrolling == scrolling) return
                    isUserScrolling = scrolling
                    if (!scrolling) {
                        val pending = pendingScrollUpdate ?: return
                        pendingScrollUpdate = null
                        if (this@ConnectionsDesign.adapter.items === pending.oldItems) {
                            commitListUpdate(pending.newItems, pending.diffResult)
                        } else {
                            applyFilter()
                        }
                    }
                }
            })
            bindAppBarElevation(binding.activityBarLayout)
        }

        binding.searchInput.doAfterTextChanged {
            query = it?.toString()?.trim().orEmpty()
            applyFilter()
        }

        binding.refreshToggleView.alpha = if (autoRefresh) 1.0f else 0.4f
        updateLiveIndicator()
        renderTotals(ConnectionSnapshot())

        coroutineContext[Job]?.invokeOnCompletion {
            binding.root.post {
                filterJob?.cancel()
                filterJob = null
                pendingScrollUpdate = null
                binding.sparklineView.cancelAnimations()
                binding.searchCard.animate().cancel()
                binding.refreshToggleView.animate().cancel()
                binding.recyclerView.itemAnimator?.endAnimations()
                binding.recyclerView.children.forEach { child ->
                    (binding.recyclerView.getChildViewHolder(child) as? ConnectionAdapter.Holder)?.cancelAnimators()
                }
                activeDetailSheet?.let { sheet ->
                    sheet.cancelAnimators()
                    sheet.dialog.dismiss()
                }
                activeDetailSheet = null
                activeConfirmDialog?.dismiss()
                activeConfirmDialog = null
                allRows = emptyList()
                prevConnStats = emptyMap()
                binding.recyclerView.adapter = null
                adapter.clear()
            }
        }
    }

    private val isContextAlive: Boolean
        get() {
            val act = context as? android.app.Activity ?: return true
            return !act.isFinishing && !act.isDestroyed
        }

    @Suppress("DEPRECATION")

    suspend fun patchSnapshot(snapshot: ConnectionSnapshot) {
        val inputs = withContext(Dispatchers.Main.immediate) {
            val sGen = ++snapshotGeneration
            val fGen = ++filterGeneration
            filterJob?.cancel()
            filterJob = null
            SnapshotInputs(
                snapshotGen = sGen,
                filterGen = fGen,
                nowMs = SystemClock.elapsedRealtime(),
                prevHasInitial = hasInitialSnapshot,
                prevTimeMs = prevSnapshotTimeMs,
                prevUpTotal = prevUploadTotal,
                prevDownTotal = prevDownloadTotal,
                prevStats = prevConnStats,
                query = query,
                oldDisplayed = adapter.items,
            )
        }

        val computed = withContext(Dispatchers.Default) {
            val counterReset = inputs.prevHasInitial &&
                (snapshot.uploadTotal < inputs.prevUpTotal || snapshot.downloadTotal < inputs.prevDownTotal)
            val effectiveHasInitial = inputs.prevHasInitial && !counterReset

            val elapsedMs = if (effectiveHasInitial) {
                (inputs.nowMs - inputs.prevTimeMs).coerceAtLeast(100L)
            } else {
                0L
            }

            val globalUpSpeed: Long
            val globalDownSpeed: Long
            if (effectiveHasInitial) {
                val deltaUp = (snapshot.uploadTotal - inputs.prevUpTotal).coerceAtLeast(0L)
                val deltaDown = (snapshot.downloadTotal - inputs.prevDownTotal).coerceAtLeast(0L)
                globalUpSpeed = (deltaUp * 1000L) / elapsedMs
                globalDownSpeed = (deltaDown * 1000L) / elapsedMs
            } else {
                globalUpSpeed = 0L
                globalDownSpeed = 0L
            }

            val conns = snapshot.connections
            val rows = ArrayList<ConnectionRow>(conns.size)
            val rowsById = HashMap<String, ConnectionRow>(conns.size)
            val nextStats = HashMap<String, LongArray>(conns.size)

            for (item in conns) {
                val prev = if (effectiveHasInitial) inputs.prevStats[item.id] else null
                val upSpeed: Long
                val downSpeed: Long

                if (effectiveHasInitial && prev != null) {
                    val dUp = (item.upload - prev[0]).coerceAtLeast(0L)
                    val dDown = (item.download - prev[1]).coerceAtLeast(0L)
                    upSpeed = (dUp * 1000L) / elapsedMs
                    downSpeed = (dDown * 1000L) / elapsedMs
                } else if (effectiveHasInitial) {
                    val windowMs = elapsedMs.coerceAtLeast(500L)
                    upSpeed = (item.upload.coerceAtLeast(0L) * 1000L) / windowMs
                    downSpeed = (item.download.coerceAtLeast(0L) * 1000L) / windowMs
                } else {
                    upSpeed = 0L
                    downSpeed = 0L
                }

                nextStats[item.id] = longArrayOf(item.upload, item.download)

                val row = ConnectionRow(
                    item = item,
                    upSpeed = upSpeed,
                    downSpeed = downSpeed,
                )
                rows.add(row)
                rowsById[item.id] = row
            }

            val filtered = filterRows(rows, inputs.query)
            val diffResult = ConnectionAdapter.calculateDiff(inputs.oldDisplayed, filtered)

            SnapshotComputation(
                counterReset = counterReset,
                globalUpSpeed = globalUpSpeed,
                globalDownSpeed = globalDownSpeed,
                rows = rows,
                rowsById = rowsById,
                nextStats = nextStats,
                filtered = filtered,
                diffResult = diffResult,
            )
        }

        withContext(Dispatchers.Main.immediate) {
            if (inputs.snapshotGen != snapshotGeneration) return@withContext

            if (computed.counterReset) {
                binding.sparklineView.reset()
            }

            prevConnStats = computed.nextStats
            prevSnapshotTimeMs = inputs.nowMs
            prevUploadTotal = snapshot.uploadTotal
            prevDownloadTotal = snapshot.downloadTotal
            hasInitialSnapshot = true

            allRows = computed.rows

            binding.speedDownView.text = "↓ ${formatByteSpeed(computed.globalDownSpeed)}"
            binding.speedUpView.text = "↑ ${formatByteSpeed(computed.globalUpSpeed)}"
            binding.sparklineView.push(computed.globalDownSpeed, computed.globalUpSpeed)
            renderTotals(snapshot)

            val detail = activeDetailSheet
            if (detail != null) {
                val liveRow = computed.rowsById[detail.connectionId]
                if (liveRow != null) {
                    detail.updateLive(liveRow)
                } else if (!detail.closed) {
                    detail.markClosed()
                }
            }

            if (inputs.filterGen == filterGeneration && adapter.items === inputs.oldDisplayed) {
                if (isUserScrolling) {
                    pendingScrollUpdate = PendingListUpdate(
                        oldItems = inputs.oldDisplayed,
                        newItems = computed.filtered,
                        diffResult = computed.diffResult,
                    )
                } else {
                    commitListUpdate(computed.filtered, computed.diffResult)
                }
            } else {
                applyFilter()
            }
        }
    }

    fun setAnimationsActive(active: Boolean) {
        if (animationsActive == active) return
        animationsActive = active
        if (!active) {
            binding.sparklineView.cancelAnimations()
            activeDetailSheet?.cancelAnimators()
        }
    }

    fun toggleSearch() {
        val searchCard = binding.searchCard
        searchCard.animate().cancel()
        val slideOffset = -density * 8f

        searchVisible = !searchVisible
        if (!searchVisible) {
            binding.searchInput.setText("")
            searchCard.animate()
                .alpha(0f)
                .translationY(slideOffset)
                .setDuration(140L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    if (!searchVisible) {
                        searchCard.visibility = View.GONE
                        searchCard.alpha = 1f
                        searchCard.translationY = 0f
                    }
                }
                .start()
        } else {
            searchCard.alpha = 0f
            searchCard.translationY = slideOffset
            searchCard.visibility = View.VISIBLE
            binding.searchInput.requestFocus()
            searchCard.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    fun toggleAutoRefresh() {
        autoRefresh = !autoRefresh
        binding.refreshToggleView.animate().cancel()
        binding.refreshToggleView.animate()
            .alpha(if (autoRefresh) 1.0f else 0.4f)
            .setDuration(160L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        updateLiveIndicator()

        if (autoRefresh) {
            requests.trySend(Request.Refresh)
        }
    }

    fun requestCloseAll() {
        if (!isContextAlive || activeConfirmDialog?.isShowing == true) return
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.close_all_connections)
            .setMessage(R.string.close_all_connections_confirm)
            .setPositiveButton(R.string.ok) { _, _ ->
                requests.trySend(Request.CloseAll)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        dialog.setOnDismissListener {
            if (activeConfirmDialog === dialog) activeConfirmDialog = null
        }
        activeConfirmDialog = dialog
    }

    private fun updateLivePillText() {
        val statusText = context.getString(
            if (autoRefresh) R.string.connections_live else R.string.connections_paused
        )
        val countText = context.getString(R.string.connections_active_count, visibleCount)
        binding.liveStatusPill.text = "$statusText · $countText"
    }

    private fun updateLiveIndicator() {
        updateLivePillText()

        if (autoRefresh) {
            liveStatusPillDrawable.setColor(
                ColorUtils.setAlphaComponent(downloadColor, if (isDarkSurface) 38 else 24)
            )
            liveStatusPillDrawable.setStroke(
                (density * 0.75f).toInt().coerceAtLeast(1),
                ColorUtils.setAlphaComponent(downloadColor, if (isDarkSurface) 88 else 56)
            )
            binding.liveStatusPill.setTextColor(downloadColor)
            binding.liveStatusPill.alpha = 1f
        } else {
            liveStatusPillDrawable.setColor(mutedPillBgColor)
            liveStatusPillDrawable.setStroke(0, Color.TRANSPARENT)
            binding.liveStatusPill.setTextColor(mutedTextColor)
            binding.liveStatusPill.alpha = 1f
        }
        binding.sparklineView.setPaused(!autoRefresh)
    }

    private fun filterRows(rows: List<ConnectionRow>, q: String): List<ConnectionRow> {
        if (q.isEmpty()) return rows
        return rows.filter { row ->
            val item = row.item
            item.host.contains(q, ignoreCase = true) ||
                item.destinationIP.contains(q, ignoreCase = true) ||
                item.process.contains(q, ignoreCase = true) ||
                item.rule.contains(q, ignoreCase = true) ||
                item.rulePayload.contains(q, ignoreCase = true) ||
                item.chains.any { it.contains(q, ignoreCase = true) }
        }
    }

    private fun applyFilter() {
        val gen = ++filterGeneration
        filterJob?.cancel()
        val sourceRows = allRows
        val q = query
        val oldDisplayed = adapter.items

        filterJob = launch(Dispatchers.Default) {
            val filtered = filterRows(sourceRows, q)
            val diffResult = ConnectionAdapter.calculateDiff(oldDisplayed, filtered)
            withContext(Dispatchers.Main.immediate) {
                if (gen != filterGeneration) return@withContext
                if (isUserScrolling) {
                    pendingScrollUpdate = PendingListUpdate(oldDisplayed, filtered, diffResult)
                } else if (adapter.items === oldDisplayed) {
                    commitListUpdate(filtered, diffResult)
                } else {
                    applyFilter()
                }
            }
        }
    }

    private fun commitListUpdate(filtered: List<ConnectionRow>, diffResult: DiffUtil.DiffResult) {
        pendingScrollUpdate = null
        adapter.applyDiff(filtered, diffResult)
        binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        visibleCount = filtered.size
        updateLivePillText()
    }

    private fun renderTotals(snapshot: ConnectionSnapshot) {
        binding.footerDownValue.text = formatByteSize(snapshot.downloadTotal)
        binding.footerUpValue.text = formatByteSize(snapshot.uploadTotal)
        binding.footerMemValue.text = formatByteSize(snapshot.memory)
    }

    private fun showDetailSheet(row: ConnectionRow) {
        if (!isContextAlive || activeDetailSheet?.dialog?.isShowing == true || activeConfirmDialog?.isShowing == true) {
            return
        }

        val dialog = AppBottomSheetDialog(context)
        val sheetBinding = DialogConnectionDetailBinding.inflate(dialog.layoutInflater)
        dialog.setContentView(sheetBinding.root)

        val holder = DetailSheetHolder(
            connectionId = row.item.id,
            dialog = dialog,
            binding = sheetBinding,
            initialRow = row,
        )

        dialog.setOnDismissListener {
            holder.cancelAnimators()
            if (activeDetailSheet === holder) {
                activeDetailSheet = null
            }
        }

        activeDetailSheet = holder
        dialog.show()
    }

    private fun makeRoundedCard(bgColor: Int, strokeColor: Int, radiusDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = density * radiusDp
            setColor(bgColor)
            if (strokeColor != Color.TRANSPARENT) {
                setStroke((density * 0.9f).toInt().coerceAtLeast(1), strokeColor)
            }
        }
    }

    private fun makeInsetHairlineDivider(insetDp: Float): InsetDrawable {
        val line = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setSize(0, (density * 0.65f).toInt().coerceAtLeast(1))
            setColor(innerHairlineColor)
        }
        val insetPx = (density * insetDp).toInt()
        return InsetDrawable(line, insetPx, 0, insetPx, 0)
    }

    private fun copyValue(label: String, value: String, snackbarAnchor: View?) {
        if (value.isEmpty()) return
        val clip = ClipData.newPlainText(label, value)
        context.getSystemService<ClipboardManager>()?.setPrimaryClip(clip)
        if (snackbarAnchor != null && snackbarAnchor.isAttachedToWindow) {
            Snackbar.make(snackbarAnchor, R.string.copied, Snackbar.LENGTH_SHORT).show()
        } else {
            launch { showToast(R.string.copied, ToastDuration.Short) }
        }
    }

    private fun formatAllDetails(item: ConnectionItem): String {
        return buildString {
            appendLine("Target: ${item.displayTarget}")
            if (item.host.isNotBlank() && item.destinationIP.isNotEmpty() && item.destinationIP != item.host) {
                appendLine("Dest IP: ${formatHostPort(item.destinationIP, item.destinationPort)}")
            }
            if (item.sourceIP.isNotEmpty()) {
                appendLine("Source: ${formatHostPort(item.sourceIP, item.sourcePort)}")
            }
            appendLine("Protocol: ${formatProtocol(item)}")
            if (item.process.isNotEmpty()) {
                appendLine("Process: ${item.process}")
            }
            appendLine("Rule: ${item.displayRule}")
            if (item.chains.isNotEmpty()) {
                appendLine("Chain: ${item.displayChain}")
            }
            if (item.id.isNotEmpty()) {
                appendLine("ID: ${item.id}")
            }
            appendLine("Traffic: ↓ ${formatByteSize(item.download)} / ↑ ${formatByteSize(item.upload)}")
            if (item.start > 0L) {
                append("Started: ${Date(item.start).format(context)}")
            }
        }.trimEnd()
    }

    private fun formatHostPort(host: String, port: Int): String {
        if (port <= 0) return host
        val addr = if (host.contains(':') && !host.startsWith('[')) "[$host]" else host
        return "$addr:$port"
    }

    private fun formatProtocol(item: ConnectionItem): String {
        val net = item.network.uppercase(Locale.US)
        return when {
            net.isNotEmpty() && item.type.isNotEmpty() -> "$net · ${item.type}"
            net.isNotEmpty() -> net
            else -> item.type
        }
    }

    private inner class DetailSheetHolder(
        val connectionId: String,
        val dialog: AppBottomSheetDialog,
        val binding: DialogConnectionDetailBinding,
        initialRow: ConnectionRow,
    ) {
        var lastItem: ConnectionItem = initialRow.item
            private set
        var closed: Boolean = false
            private set

        private val protocolChipDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = density * 10f
        }
        private val statusPillDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = density * 12f
            setColor(ColorUtils.setAlphaComponent(downloadColor, if (isDarkSurface) 38 else 24))
            setStroke(
                (density * 0.75f).toInt().coerceAtLeast(1),
                ColorUtils.setAlphaComponent(downloadColor, if (isDarkSurface) 88 else 56)
            )
        }

        init {
            binding.detailProtocolChip.background = protocolChipDrawable
            binding.detailStatusPill.background = statusPillDrawable
            binding.detailStatusPill.alpha = 1f
            binding.detailStatusText.setTextColor(downloadColor)
            binding.detailDurationView.setTextColor(
                ColorUtils.setAlphaComponent(downloadColor, if (isDarkSurface) 220 else 200)
            )

            binding.detailMonitorCard.background = makeRoundedCard(sheetInsetBgColor, sheetInsetStrokeColor, 16f)
            binding.detailMetricVDivider.setBackgroundColor(innerHairlineColor)
            binding.detailMonitorHDivider.setBackgroundColor(innerHairlineColor)

            binding.detailFieldsCard.background = makeRoundedCard(sheetInsetBgColor, sheetInsetStrokeColor, 14f)
            binding.detailFieldsCard.dividerDrawable = makeInsetHairlineDivider(14f)
            binding.detailActionsDivider.setBackgroundColor(innerHairlineColor)

            binding.detailDownLabel.text = "↓ ${context.getString(R.string.connection_download)}"
            binding.detailDownLabel.setTextColor(downloadColor)
            binding.detailUpLabel.text = "↑ ${context.getString(R.string.connection_upload)}"
            binding.detailUpLabel.setTextColor(uploadColor)

            binding.detailCopyTargetButton.backgroundTintList = ColorStateList.valueOf(tonalBtnBgColor)
            binding.detailCopyTargetButton.setTextColor(tonalBtnTextColor)

            binding.detailCopyAllButton.backgroundTintList = ColorStateList.valueOf(tonalBtnBgColor)
            binding.detailCopyAllButton.setTextColor(tonalBtnTextColor)

            binding.detailCloseButton.backgroundTintList = ColorStateList.valueOf(dangerTonalBgColor)
            binding.detailCloseButton.setTextColor(dangerColor)

            bindTapToCopy(binding.detailHeroTarget, "target") { lastItem.displayTarget }
            bindTapToCopy(binding.detailRowTarget, "target") { lastItem.displayTarget }
            bindTapToCopy(binding.detailRowDestIp, "dest_ip") {
                formatHostPort(lastItem.destinationIP, lastItem.destinationPort)
            }
            bindTapToCopy(binding.detailRowSource, "source") {
                formatHostPort(lastItem.sourceIP, lastItem.sourcePort)
            }
            bindTapToCopy(binding.detailRowType, "protocol") { formatProtocol(lastItem) }
            bindTapToCopy(binding.detailRowProcess, "process") { lastItem.process }
            bindTapToCopy(binding.detailRowRule, "rule") { lastItem.displayRule }
            bindTapToCopy(binding.detailRowChain, "chain") { lastItem.displayChain }
            bindTapToCopy(binding.detailRowId, "id") { lastItem.id }
            bindTapToCopy(binding.detailRowStarted, "started") {
                if (lastItem.start > 0L) Date(lastItem.start).format(context) else ""
            }

            binding.detailCopyTargetButton.setOnClickListener {
                copyValue("target", lastItem.displayTarget, binding.root)
            }
            binding.detailCopyAllButton.setOnClickListener {
                copyValue("connection", formatAllDetails(lastItem), binding.root)
            }
            binding.detailCloseButton.setOnClickListener {
                if (!closed) {
                    binding.detailCloseButton.isEnabled = false
                    requests.trySend(Request.CloseOne(connectionId))
                }
            }

            bindStaticFields(initialRow.item)
            updateLive(initialRow)
        }

        private fun bindTapToCopy(rowView: View, label: String, provider: () -> String) {
            rowView.setOnClickListener {
                copyValue(label, provider(), binding.root)
            }
        }

        private fun bindStaticFields(item: ConnectionItem) {
            val proto = formatProtocol(item)
            val net = item.network.uppercase(Locale.US)
            val protoAccent = when (net) {
                "TCP" -> downloadColor
                "UDP" -> uploadColor
                else -> mutedTextColor
            }
            binding.detailProtocolChip.text = proto
            binding.detailProtocolChip.setTextColor(protoAccent)
            protocolChipDrawable.setColor(
                ColorUtils.setAlphaComponent(protoAccent, if (isDarkSurface) 38 else 24)
            )

            binding.detailHeroTarget.text = item.displayTarget
            binding.detailValueTarget.text = item.displayTarget

            if (item.host.isNotBlank() && item.destinationIP.isNotEmpty() && item.destinationIP != item.host) {
                binding.detailRowDestIp.visibility = View.VISIBLE
                binding.detailValueDestIp.text = formatHostPort(item.destinationIP, item.destinationPort)
            } else {
                binding.detailRowDestIp.visibility = View.GONE
            }

            if (item.sourceIP.isNotEmpty()) {
                binding.detailRowSource.visibility = View.VISIBLE
                binding.detailValueSource.text = formatHostPort(item.sourceIP, item.sourcePort)
            } else {
                binding.detailRowSource.visibility = View.GONE
            }

            binding.detailValueType.text = proto

            if (item.process.isNotEmpty()) {
                binding.detailRowProcess.visibility = View.VISIBLE
                binding.detailValueProcess.text = item.process
            } else {
                binding.detailRowProcess.visibility = View.GONE
            }

            binding.detailValueRule.text = item.displayRule

            if (item.chains.isNotEmpty()) {
                binding.detailRowChain.visibility = View.VISIBLE
                binding.detailValueChain.text = item.displayChain
            } else {
                binding.detailRowChain.visibility = View.GONE
            }

            if (item.id.isNotEmpty()) {
                binding.detailRowId.visibility = View.VISIBLE
                binding.detailValueId.text = item.id
            } else {
                binding.detailRowId.visibility = View.GONE
            }

            if (item.start > 0L) {
                binding.detailRowStarted.visibility = View.VISIBLE
                binding.detailValueStarted.text = Date(item.start).format(context)
            } else {
                binding.detailRowStarted.visibility = View.GONE
            }
        }

        fun updateLive(row: ConnectionRow) {
            val item = row.item
            if (item.displayTarget != lastItem.displayTarget ||
                item.displayChain != lastItem.displayChain ||
                item.displayRule != lastItem.displayRule
            ) {
                bindStaticFields(item)
            }
            lastItem = item

            binding.detailDownSpeedView.text = formatByteSpeed(row.downSpeed)
            binding.detailDownTotalView.text = context.getString(
                R.string.connection_total_prefix,
                formatByteSize(item.download),
            )
            binding.detailUpSpeedView.text = formatByteSpeed(row.upSpeed)
            binding.detailUpTotalView.text = context.getString(
                R.string.connection_total_prefix,
                formatByteSize(item.upload),
            )

            if (item.start > 0L) {
                binding.detailDurationView.visibility = View.VISIBLE
                binding.detailDurationView.text = "· ${formatDurationCompact(System.currentTimeMillis() - item.start)}"
            } else {
                binding.detailDurationView.visibility = View.GONE
            }

            binding.detailSparklineView.push(row.downSpeed, row.upSpeed)
        }

        fun markClosed() {
            if (closed) return
            closed = true

            statusPillDrawable.setColor(mutedPillBgColor)
            statusPillDrawable.setStroke(0, Color.TRANSPARENT)
            binding.detailStatusText.setText(R.string.connection_status_closed)
            binding.detailStatusText.setTextColor(mutedTextColor)
            binding.detailDurationView.setTextColor(mutedTextColor)

            binding.detailDownSpeedView.text = formatByteSpeed(0L)
            binding.detailUpSpeedView.text = formatByteSpeed(0L)
            binding.detailSparklineView.push(0L, 0L)
            binding.detailSparklineView.setPaused(true)

            binding.detailCloseButton.isEnabled = false
            binding.detailCloseButton.alpha = 0.42f
        }

        fun cancelAnimators() {
            binding.detailSparklineView.cancelAnimations()
        }
    }

    private class SnapshotInputs(
        val snapshotGen: Long,
        val filterGen: Long,
        val nowMs: Long,
        val prevHasInitial: Boolean,
        val prevTimeMs: Long,
        val prevUpTotal: Long,
        val prevDownTotal: Long,
        val prevStats: Map<String, LongArray>,
        val query: String,
        val oldDisplayed: List<ConnectionRow>,
    )

    private class SnapshotComputation(
        val counterReset: Boolean,
        val globalUpSpeed: Long,
        val globalDownSpeed: Long,
        val rows: List<ConnectionRow>,
        val rowsById: Map<String, ConnectionRow>,
        val nextStats: Map<String, LongArray>,
        val filtered: List<ConnectionRow>,
        val diffResult: DiffUtil.DiffResult,
    )

    private class PendingListUpdate(
        val oldItems: List<ConnectionRow>,
        val newItems: List<ConnectionRow>,
        val diffResult: DiffUtil.DiffResult,
    )
}
