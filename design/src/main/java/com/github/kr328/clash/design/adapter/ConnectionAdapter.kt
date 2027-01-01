package com.github.kr328.clash.design.adapter

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.model.ConnectionItem
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.*
import java.util.Locale

data class ConnectionRow(val item: ConnectionItem, val upSpeed: Long = 0L, val downSpeed: Long = 0L)

internal class ConnectionAdapter(
    private val context: Context,
    private val palette: ConnectionPalette,
    private val onClick: (ConnectionRow) -> Unit,
    private val onClose: (ConnectionItem) -> Unit,
) : RecyclerView.Adapter<ConnectionAdapter.Holder>() {

    private val cumulativeLabel = context.getString(R.string.connection_cumulative_label)
    private val activeDownPillBg = palette.alpha(palette.download, 38, 24)
    private val activeUpPillBg = palette.alpha(palette.upload, 38, 24)
    private val idlePillBg = palette.alpha(palette.mutedText, 34, 22)
    private val argbEvaluator = ArgbEvaluator()
    private val stableIds = HashMap<String, Long>()
    private var nextStableId = 1L

    var items: List<ConnectionRow> = emptyList()
        private set

    init { setHasStableIds(true) }

    class Holder(val cardRoot: View, p: ConnectionPalette) : RecyclerView.ViewHolder(cardRoot) {
        val activityBar: View = cardRoot.findViewById(R.id.activity_bar)
        val targetView: TextView = cardRoot.findViewById(R.id.target_view)
        val protocolBadgeView: TextView = cardRoot.findViewById(R.id.protocol_badge_view)
        val metaView: TextView = cardRoot.findViewById(R.id.meta_view)
        val chainView: TextView = cardRoot.findViewById(R.id.chain_view)
        val trafficView: TextView = cardRoot.findViewById(R.id.traffic_view)
        val speedDownView: TextView = cardRoot.findViewById(R.id.speed_down_view)
        val speedUpView: TextView = cardRoot.findViewById(R.id.speed_up_view)
        val closeView: ImageView = cardRoot.findViewById(R.id.close_view)

        val activityBarBg = p.roundedRect(p.idleBar, radiusDp = 2f)
        val protocolBadgeBg = p.roundedRect(0, radiusDp = 6f)
        val downPillBg = p.roundedRect(0, radiusDp = 8f)
        val upPillBg = p.roundedRect(0, radiusDp = 8f)

        var current: ConnectionRow? = null; var boundId: String? = null
        var currentBarColor = p.idleBar; var targetBarColor = p.idleBar
        var barColorAnimator: ValueAnimator? = null
        var lastDownSpeed = -1L; var lastUpSpeed = -1L
        var lastDownloadBytes = -1L; var lastUploadBytes = -1L
        var lastCloseClickId: String? = null; var lastCloseClickElapsedMs = 0L

        init {
            activityBar.background = activityBarBg; protocolBadgeView.background = protocolBadgeBg
            speedDownView.background = downPillBg; speedUpView.background = upPillBg
        }

        fun cancelAnimators() {
            barColorAnimator?.cancel(); barColorAnimator = null
            currentBarColor = targetBarColor; activityBarBg.setColor(targetBarColor)
        }
    }

    fun applyDiff(newItems: List<ConnectionRow>, diffResult: DiffUtil.DiffResult) {
        val oldItems = items
        for (row in newItems) stableIds.getOrPut(row.item.id) { nextStableId++ }
        items = newItems
        diffResult.dispatchUpdatesTo(this)
        if (stableIds.size > 512) {
            val live = HashSet<String>(oldItems.size + newItems.size)
            for (r in oldItems) live.add(r.item.id); for (r in newItems) live.add(r.item.id)
            stableIds.keys.retainAll(live)
        }
    }

    fun clear() {
        val oldSize = items.size; items = emptyList(); stableIds.clear()
        if (oldSize > 0 && hasObservers()) notifyItemRangeRemoved(0, oldSize)
    }

    override fun getItemId(position: Int): Long = stableIds.getOrPut(items[position].item.id) { nextStableId++ }
    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(context.layoutInflater.inflate(R.layout.adapter_connection, parent, false), palette).apply {
            cardRoot.background = palette.cardRipple(14f)
            chainView.setTextColor(palette.chainAccent)
            val dp13 = palette.dp(13f)
            AppCompatResources.getDrawable(context, R.drawable.ic_connection_usage)?.mutate()?.let { raw ->
                val d = DrawableCompat.wrap(raw)
                DrawableCompat.setTint(d, palette.mutedText); d.setBounds(0, 0, dp13, dp13)
                trafficView.setCompoundDrawablesRelative(d, null, null, null)
            }
            ImageViewCompat.setImageTintList(closeView, ColorStateList.valueOf(palette.closeIcon))
            cardRoot.setOnClickListener { current?.let(onClick) }
            closeView.setOnClickListener {
                val item = current?.item ?: return@setOnClickListener
                val now = SystemClock.elapsedRealtime()
                if (lastCloseClickId == item.id && now - lastCloseClickElapsedMs < 500L) return@setOnClickListener
                lastCloseClickId = item.id; lastCloseClickElapsedMs = now; onClose(item)
            }
        }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        val row = items[position]
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_TRAFFIC_ONLY } && holder.boundId == row.item.id) {
            holder.current = row; bindTrafficAndActivity(holder, row, true); return
        }
        onBindViewHolder(holder, position)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = items[position]; val item = row.item
        val sameItem = holder.boundId == item.id
        if (!sameItem) { holder.cancelAnimators(); holder.boundId = item.id }
        holder.current = row; holder.targetView.text = item.displayTarget

        val net = item.network.uppercase(Locale.US)
        holder.protocolBadgeView.visibility = if (net.isNotEmpty()) View.VISIBLE else View.GONE
        if (net.isNotEmpty()) {
            val accent = palette.protocolAccent(net)
            holder.protocolBadgeView.text = net; holder.protocolBadgeView.setTextColor(accent)
            holder.protocolBadgeBg.setColor(palette.alpha(accent, 42, 26))
        }

        holder.metaView.text = buildString(48) {
            fun add(s: String) { if (s.isNotEmpty()) { if (isNotEmpty()) append(" · "); append(s) } }
            add(item.type); add(item.displayRule); add(item.process)
        }

        val chain = item.displayChain
        holder.chainView.visibility = if (chain.isNotEmpty()) View.VISIBLE else View.GONE
        if (chain.isNotEmpty()) holder.chainView.text = chain
        bindTrafficAndActivity(holder, row, sameItem)
    }

    private fun bindTrafficAndActivity(h: Holder, row: ConnectionRow, animate: Boolean) {
        val item = row.item
        if (h.lastDownloadBytes != item.download || h.lastUploadBytes != item.upload) {
            h.lastDownloadBytes = item.download; h.lastUploadBytes = item.upload
            h.trafficView.text = "$cumulativeLabel ↓\u00A0${formatByteSize(item.download)} ↑\u00A0${formatByteSize(item.upload)}"
        }
        val down = row.downSpeed.coerceAtLeast(0L); val up = row.upSpeed.coerceAtLeast(0L)
        transitionBarColor(h, if (down <= 0L && up <= 0L) palette.idleBar else if (up > down) palette.upload else palette.download, animate)
        h.lastDownSpeed = bindSpeedPill(h.speedDownView, h.downPillBg, down, h.lastDownSpeed, activeDownPillBg, palette.download, "↓")
        h.lastUpSpeed = bindSpeedPill(h.speedUpView, h.upPillBg, up, h.lastUpSpeed, activeUpPillBg, palette.upload, "↑")
    }

    private fun bindSpeedPill(v: TextView, bg: GradientDrawable, speed: Long, last: Long, activeBg: Int, activeColor: Int, prefix: String): Long {
        if (speed == last) return last
        val active = speed > 0L
        if (last < 0L || active != (last > 0L)) {
            bg.setColor(if (active) activeBg else idlePillBg)
            v.setTextColor(if (active) activeColor else palette.mutedText)
        }
        v.text = if (active) "$prefix ${formatByteSpeed(speed)}" else "$prefix 0 B/s"
        return speed
    }

    private fun transitionBarColor(h: Holder, target: Int, animate: Boolean) {
        if (!animate) {
            h.barColorAnimator?.cancel(); h.barColorAnimator = null
            h.currentBarColor = target; h.targetBarColor = target; h.activityBarBg.setColor(target); return
        }
        if (h.targetBarColor == target) return
        h.barColorAnimator?.cancel(); h.targetBarColor = target
        h.barColorAnimator = ValueAnimator.ofObject(argbEvaluator, h.currentBarColor, target).apply {
            duration = 260L; interpolator = DecelerateInterpolator()
            addUpdateListener { val c = it.animatedValue as Int; h.currentBarColor = c; h.activityBarBg.setColor(c) }
            start()
        }
    }

    override fun onViewDetachedFromWindow(holder: Holder) { holder.cancelAnimators(); super.onViewDetachedFromWindow(holder) }

    override fun onViewRecycled(holder: Holder) {
        holder.cancelAnimators(); holder.current = null; holder.boundId = null
        holder.lastDownSpeed = -1L; holder.lastUpSpeed = -1L; holder.lastDownloadBytes = -1L; holder.lastUploadBytes = -1L
        holder.lastCloseClickId = null; holder.lastCloseClickElapsedMs = 0L
        super.onViewRecycled(holder)
    }

    companion object {
        const val PAYLOAD_TRAFFIC_ONLY = "TRAFFIC_ONLY"
        fun calculateDiff(oldList: List<ConnectionRow>, newList: List<ConnectionRow>): DiffUtil.DiffResult =
            DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = oldList.size
                override fun getNewListSize() = newList.size
                override fun areItemsTheSame(o: Int, n: Int) = oldList[o].item.id == newList[n].item.id
                override fun areContentsTheSame(o: Int, n: Int) = oldList[o] == newList[n]
                override fun getChangePayload(o: Int, n: Int) =
                    if (oldList[o].item.hasSameMetadata(newList[n].item)) PAYLOAD_TRAFFIC_ONLY else null
            }, false)
    }
}
