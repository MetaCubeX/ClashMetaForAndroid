package com.github.kr328.clash.design.adapter

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.model.ConnectionItem
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.formatByteSize
import com.github.kr328.clash.design.util.formatByteSpeed
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.resolveThemedColor
import java.util.Locale

data class ConnectionRow(
    val item: ConnectionItem,
    val upSpeed: Long = 0L,
    val downSpeed: Long = 0L,
)

class ConnectionAdapter(
    private val context: Context,
    private val onClick: (ConnectionRow) -> Unit,
    private val onClose: (ConnectionItem) -> Unit,
) : RecyclerView.Adapter<ConnectionAdapter.Holder>() {

    private val density = context.resources.displayMetrics.density
    private val colorSurface = context.resolveThemedColor(com.google.android.material.R.attr.colorSurface)
    private val isDarkSurface = ColorUtils.calculateLuminance(colorSurface) < 0.5
    private val cumulativeLabel = context.getString(R.string.connection_cumulative_label)
    private val cardRippleColor = ColorStateList.valueOf(
        ColorUtils.setAlphaComponent(
            context.resolveThemedColor(com.google.android.material.R.attr.colorOnSurface),
            if (isDarkSurface) 34 else 22
        )
    )

    // Cohesive CMFA Sapphire-Blue & Indigo-Violet palette (zero green).
    private val activeDownloadColor = if (isDarkSurface) 0xFF60A5FA.toInt() else 0xFF2563EB.toInt()
    private val activeUploadColor = if (isDarkSurface) 0xFFA78BFA.toInt() else 0xFF6366F1.toInt()
    private val cardBgColor = if (isDarkSurface) 0xFF1C212B.toInt() else 0xFFFFFFFF.toInt()
    private val cardStrokeColor = if (isDarkSurface) 0xFF2B3342.toInt() else 0xFFE3E8F0.toInt()
    private val idleBarColor = if (isDarkSurface) 0xFF333D4F.toInt() else 0xFFD0D9E8.toInt()
    private val mutedBadgeTextColor = if (isDarkSurface) 0xFF94A3B8.toInt() else 0xFF64748B.toInt()
    private val closeIconColor = if (isDarkSurface) 0xFF7B899E.toInt() else 0xFF8A96A8.toInt()

    private val argbEvaluator = ArgbEvaluator()
    private val stableIds = HashMap<String, Long>()
    private var nextStableId = 1L

    var items: List<ConnectionRow> = emptyList()
        private set

    init {
        setHasStableIds(true)
    }

    class Holder(root: View, density: Float, initialBarColor: Int) : RecyclerView.ViewHolder(root) {
        val cardRoot: View = root.findViewById(R.id.card_root)
        val activityBar: View = root.findViewById(R.id.activity_bar)
        val targetView: TextView = root.findViewById(R.id.target_view)
        val protocolBadgeView: TextView = root.findViewById(R.id.protocol_badge_view)
        val metaView: TextView = root.findViewById(R.id.meta_view)
        val chainView: TextView = root.findViewById(R.id.chain_view)
        val usageIconView: ImageView = root.findViewById(R.id.usage_icon_view)
        val trafficView: TextView = root.findViewById(R.id.traffic_view)
        val speedView: TextView = root.findViewById(R.id.speed_view)
        val closeView: ImageView = root.findViewById(R.id.close_view)

        val activityBarDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = density * 2f
            setColor(initialBarColor)
        }

        val protocolBadgeDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = density * 6f
        }

        val speedPillDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = density * 8f
        }

        var current: ConnectionRow? = null
        var boundId: String? = null
        var currentBarColor: Int = initialBarColor
        var targetBarColor: Int = initialBarColor
        var barColorAnimator: ValueAnimator? = null
        var lastSpeedPillColor: Int = 0
        var lastSpeedPillBgAlpha: Int = -1

        init {
            activityBar.background = activityBarDrawable
            protocolBadgeView.background = protocolBadgeDrawable
            speedView.background = speedPillDrawable
        }

        fun cancelAnimators() {
            barColorAnimator?.cancel()
            barColorAnimator = null
        }
    }

    fun applyDiff(newItems: List<ConnectionRow>, diffResult: DiffUtil.DiffResult) {
        val oldItems = items
        for (row in newItems) {
            if (!stableIds.containsKey(row.item.id)) {
                stableIds[row.item.id] = nextStableId++
            }
        }

        items = newItems
        diffResult.dispatchUpdatesTo(this)

        if (stableIds.size > 512) {
            val live = HashSet<String>(oldItems.size + newItems.size)
            for (row in oldItems) live.add(row.item.id)
            for (row in newItems) live.add(row.item.id)
            val iter = stableIds.keys.iterator()
            while (iter.hasNext()) {
                if (!live.contains(iter.next())) {
                    iter.remove()
                }
            }
        }
    }

    fun pruneStableIds() {
        if (stableIds.size <= items.size) return
        val live = HashSet<String>(items.size)
        for (row in items) live.add(row.item.id)
        val iter = stableIds.keys.iterator()
        while (iter.hasNext()) {
            if (!live.contains(iter.next())) {
                iter.remove()
            }
        }
    }

    fun clear() {
        val oldSize = items.size
        items = emptyList()
        stableIds.clear()
        if (oldSize > 0 && hasObservers()) {
            notifyItemRangeRemoved(0, oldSize)
        }
    }

    override fun getItemId(position: Int): Long {
        val id = items[position].item.id
        var mapped = stableIds[id]
        if (mapped == null) {
            mapped = nextStableId++
            stableIds[id] = mapped
        }
        return mapped
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = context.layoutInflater.inflate(R.layout.adapter_connection, parent, false)
        val holder = Holder(view, density, idleBarColor)

        val cornerRadiusPx = density * 14f
        val content = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(cardBgColor)
            setStroke((density * 1f).toInt().coerceAtLeast(1), cardStrokeColor)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(Color.WHITE)
        }
        holder.cardRoot.background = RippleDrawable(cardRippleColor, content, mask)

        ImageViewCompat.setImageTintList(holder.usageIconView, ColorStateList.valueOf(mutedBadgeTextColor))
        ImageViewCompat.setImageTintList(holder.closeView, ColorStateList.valueOf(closeIconColor))

        holder.cardRoot.setOnClickListener {
            holder.current?.let(onClick)
        }
        holder.closeView.setOnClickListener {
            holder.current?.item?.let(onClose)
        }
        return holder
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_TRAFFIC_ONLY }) {
            val row = items[position]
            holder.current = row
            bindTrafficAndActivity(holder, row, animateTransitions = true)
            return
        }
        onBindViewHolder(holder, position)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = items[position]
        val item = row.item
        val sameItem = holder.boundId == item.id
        if (!sameItem) {
            holder.cancelAnimators()
            holder.boundId = item.id
        }
        holder.current = row

        holder.targetView.text = item.displayTarget

        val net = item.network.uppercase(Locale.US)
        if (net.isNotEmpty()) {
            holder.protocolBadgeView.visibility = View.VISIBLE
            holder.protocolBadgeView.text = net
            val badgeAccent = when (net) {
                "TCP" -> activeDownloadColor
                "UDP" -> activeUploadColor
                else -> mutedBadgeTextColor
            }
            holder.protocolBadgeView.setTextColor(badgeAccent)
            holder.protocolBadgeDrawable.setColor(
                ColorUtils.setAlphaComponent(badgeAccent, if (isDarkSurface) 42 else 26)
            )
        } else {
            holder.protocolBadgeView.visibility = View.GONE
        }

        val metaBuilder = StringBuilder(48)
        if (item.type.isNotEmpty()) {
            metaBuilder.append(item.type)
        }
        val ruleText = item.displayRule
        if (ruleText.isNotEmpty()) {
            if (metaBuilder.isNotEmpty()) metaBuilder.append(" · ")
            metaBuilder.append(ruleText)
        }
        if (item.process.isNotEmpty()) {
            if (metaBuilder.isNotEmpty()) metaBuilder.append(" · ")
            metaBuilder.append(item.process)
        }
        holder.metaView.text = metaBuilder.toString()

        val chain = item.displayChain
        if (chain.isNotEmpty()) {
            holder.chainView.visibility = View.VISIBLE
            holder.chainView.text = chain
        } else {
            holder.chainView.visibility = View.GONE
        }

        bindTrafficAndActivity(holder, row, animateTransitions = sameItem)
    }

    private fun bindTrafficAndActivity(
        holder: Holder,
        row: ConnectionRow,
        animateTransitions: Boolean,
    ) {
        val item = row.item
        holder.trafficView.text =
            "$cumulativeLabel ↓\u00A0${formatByteSize(item.download)} ↑\u00A0${formatByteSize(item.upload)}"

        val hasUp = row.upSpeed > 0L
        val hasDown = row.downSpeed > 0L
        val hasLiveSpeed = hasUp || hasDown
        val accentColor = if (row.upSpeed > row.downSpeed) activeUploadColor else activeDownloadColor
        val desiredBarColor = if (hasLiveSpeed) accentColor else idleBarColor

        transitionBarColor(holder, desiredBarColor, animateTransitions)

        val pillColor = if (hasLiveSpeed) accentColor else mutedBadgeTextColor
        val pillBgAlpha = if (hasLiveSpeed) {
            if (isDarkSurface) 38 else 24
        } else {
            if (isDarkSurface) 34 else 22
        }
        if (holder.lastSpeedPillColor != pillColor || holder.lastSpeedPillBgAlpha != pillBgAlpha) {
            holder.lastSpeedPillColor = pillColor
            holder.lastSpeedPillBgAlpha = pillBgAlpha
            holder.speedPillDrawable.setColor(ColorUtils.setAlphaComponent(pillColor, pillBgAlpha))
            holder.speedView.setTextColor(pillColor)
        }

        holder.speedView.text = when {
            hasDown && hasUp -> "↓ ${formatByteSpeed(row.downSpeed)} ↑ ${formatByteSpeed(row.upSpeed)}"
            hasDown -> "↓ ${formatByteSpeed(row.downSpeed)}"
            hasUp -> "↑ ${formatByteSpeed(row.upSpeed)}"
            else -> IDLE_SPEED_TEXT
        }
    }

    private fun transitionBarColor(holder: Holder, targetColor: Int, animate: Boolean) {
        if (!animate) {
            holder.barColorAnimator?.cancel()
            holder.barColorAnimator = null
            holder.currentBarColor = targetColor
            holder.targetBarColor = targetColor
            holder.activityBarDrawable.setColor(targetColor)
            return
        }
        if (holder.targetBarColor == targetColor) return

        holder.barColorAnimator?.cancel()
        holder.targetBarColor = targetColor
        val startColor = holder.currentBarColor
        holder.barColorAnimator = ValueAnimator.ofObject(argbEvaluator, startColor, targetColor).apply {
            duration = 260L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val color = anim.animatedValue as Int
                holder.currentBarColor = color
                holder.activityBarDrawable.setColor(color)
            }
            start()
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.cancelAnimators()
        holder.current = null
        holder.boundId = null
        holder.lastSpeedPillColor = 0
        holder.lastSpeedPillBgAlpha = -1
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = items.size

    private class RowDiffCallback(
        private val oldList: List<ConnectionRow>,
        private val newList: List<ConnectionRow>,
    ) : DiffUtil.Callback() {
        override fun getOldListSize(): Int = oldList.size
        override fun getNewListSize(): Int = newList.size

        override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            return oldList[oldItemPosition].item.id == newList[newItemPosition].item.id
        }

        override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            val oldRow = oldList[oldItemPosition]
            val newRow = newList[newItemPosition]
            return oldRow.item == newRow.item &&
                oldRow.upSpeed == newRow.upSpeed &&
                oldRow.downSpeed == newRow.downSpeed
        }

        override fun getChangePayload(oldItemPosition: Int, newItemPosition: Int): Any? {
            val oldItem = oldList[oldItemPosition].item
            val newItem = newList[newItemPosition].item
            val sameStructure = oldItem.displayTarget == newItem.displayTarget &&
                oldItem.network == newItem.network &&
                oldItem.type == newItem.type &&
                oldItem.displayRule == newItem.displayRule &&
                oldItem.process == newItem.process &&
                oldItem.displayChain == newItem.displayChain
            return if (sameStructure) PAYLOAD_TRAFFIC_ONLY else null
        }
    }

    companion object {
        const val PAYLOAD_TRAFFIC_ONLY = "TRAFFIC_ONLY"
        private const val IDLE_SPEED_TEXT = "↓ 0 B/s ↑ 0 B/s"

        fun calculateDiff(
            oldItems: List<ConnectionRow>,
            newItems: List<ConnectionRow>,
        ): DiffUtil.DiffResult {
            return DiffUtil.calculateDiff(RowDiffCallback(oldItems, newItems), false)
        }
    }
}
