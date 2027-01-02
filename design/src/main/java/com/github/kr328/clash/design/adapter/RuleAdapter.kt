package com.github.kr328.clash.design.adapter

import android.content.Context
import android.view.*
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.model.RuleInfo
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.layoutInflater
import com.google.android.material.switchmaterial.SwitchMaterial

class RuleAdapter(
    private val context: Context,
    private val onToggleDisabled: (RuleInfo, Boolean) -> Unit,
) : RecyclerView.Adapter<RuleAdapter.Holder>() {

    class Holder(root: View) : RecyclerView.ViewHolder(root) {
        val payloadView: TextView = root.findViewById(R.id.payload_view)
        val metaView: TextView = root.findViewById(R.id.meta_view)
        val enableSwitch: SwitchMaterial = root.findViewById(R.id.enable_switch)
        var current: RuleInfo? = null; var binding = false
    }

    var items: List<RuleInfo> = emptyList()
        private set

    init { setHasStableIds(true) }

    fun applyDiff(newItems: List<RuleInfo>, diffResult: DiffUtil.DiffResult) { items = newItems; diffResult.dispatchUpdatesTo(this) }

    fun notifyRuleStateRebind(ruleIndex: Int) {
        items.indexOfFirst { it.index == ruleIndex }.takeIf { it >= 0 }?.let { notifyItemChanged(it, PAYLOAD_DISABLED_ONLY) }
    }

    fun clear() {
        val oldSize = items.size; items = emptyList()
        if (oldSize > 0 && hasObservers()) notifyItemRangeRemoved(0, oldSize)
    }

    override fun getItemId(position: Int): Long = items[position].index.toLong()
    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(context.layoutInflater.inflate(R.layout.adapter_rule, parent, false)).apply {
            enableSwitch.setOnCheckedChangeListener { _, isChecked -> if (!binding) current?.let { onToggleDisabled(it, !isChecked) } }
        }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        val item = items[position]
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_DISABLED_ONLY } && holder.current?.index == item.index) {
            val prev = holder.current; holder.binding = true; holder.current = item
            if (prev == null || prev.proxy != item.proxy || prev.size != item.size || prev.hitCount != item.hitCount || prev.missCount != item.missCount) {
                bindMetaText(holder, item)
            }
            bindDisabledState(holder, item); holder.binding = false; return
        }
        onBindViewHolder(holder, position)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]; holder.binding = true; holder.current = item
        val title = if (item.payload.isBlank()) "#${item.index + 1} ${item.type}" else "#${item.index + 1} ${item.type}, ${item.payload}"
        holder.payloadView.text = title; holder.enableSwitch.contentDescription = title
        bindMetaText(holder, item); bindDisabledState(holder, item); holder.binding = false
    }

    private fun bindMetaText(holder: Holder, item: RuleInfo) {
        holder.metaView.text = buildString(48) {
            append(item.proxy)
            if (item.size >= 0) append(" · ").append(item.size)
            if (item.hitCount > 0L || item.missCount > 0L) append(" · ").append(context.getString(R.string.format_rule_stats, item.hitCount, item.missCount))
        }
    }

    private fun bindDisabledState(holder: Holder, item: RuleInfo) {
        val alpha = if (item.disabled) 0.45f else 1.0f
        holder.payloadView.alpha = alpha; holder.metaView.alpha = alpha
        if (holder.enableSwitch.isChecked != !item.disabled) holder.enableSwitch.isChecked = !item.disabled
    }

    override fun onViewRecycled(holder: Holder) { holder.current = null; super.onViewRecycled(holder) }

    companion object {
        const val PAYLOAD_DISABLED_ONLY = "DISABLED_ONLY"
        fun calculateDiff(oldList: List<RuleInfo>, newList: List<RuleInfo>): DiffUtil.DiffResult =
            DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = oldList.size
                override fun getNewListSize() = newList.size
                override fun areItemsTheSame(o: Int, n: Int) = oldList[o].index == newList[n].index
                override fun areContentsTheSame(o: Int, n: Int) = oldList[o] == newList[n]
                override fun getChangePayload(o: Int, n: Int): Any? {
                    val a = oldList[o]; val b = newList[n]
                    return if (a.type == b.type && a.payload == b.payload && a.proxy == b.proxy && a.size == b.size) PAYLOAD_DISABLED_ONLY else null
                }
            }, false)
    }
}
