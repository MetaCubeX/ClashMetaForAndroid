package com.github.kr328.clash.design.adapter

import android.content.Context
import android.view.View
import android.view.ViewGroup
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
        var current: RuleInfo? = null
        var binding: Boolean = false
    }

    var items: List<RuleInfo> = emptyList()
        private set

    init {
        setHasStableIds(true)
    }

    fun applyDiff(newItems: List<RuleInfo>, diffResult: DiffUtil.DiffResult) {
        items = newItems
        diffResult.dispatchUpdatesTo(this)
    }

    fun notifyStateRebind() {
        if (items.isNotEmpty()) {
            notifyItemRangeChanged(0, items.size, PAYLOAD_DISABLED_ONLY)
        }
    }

    fun clear() {
        val oldSize = items.size
        items = emptyList()
        if (oldSize > 0 && hasObservers()) {
            notifyItemRangeRemoved(0, oldSize)
        }
    }

    override fun getItemId(position: Int): Long = items[position].index.toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = context.layoutInflater.inflate(R.layout.adapter_rule, parent, false)
        val holder = Holder(view)
        holder.enableSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (holder.binding) return@setOnCheckedChangeListener
            val item = holder.current ?: return@setOnCheckedChangeListener
            onToggleDisabled(item, !isChecked)
        }
        return holder
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_DISABLED_ONLY }) {
            val item = items[position]
            val prev = holder.current
            holder.binding = true
            holder.current = item
            bindDynamicState(holder, item, prev)
            holder.binding = false
            return
        }
        onBindViewHolder(holder, position)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.binding = true
        holder.current = item

        val title = if (item.payload.isBlank()) {
            "#${item.index + 1} ${item.type}"
        } else {
            "#${item.index + 1} ${item.type}, ${item.payload}"
        }
        holder.payloadView.text = title
        bindMetaText(holder, item)
        bindDisabledState(holder, item)

        holder.binding = false
    }

    private fun bindDynamicState(holder: Holder, item: RuleInfo, prev: RuleInfo?) {
        if (prev == null ||
            prev.proxy != item.proxy ||
            prev.size != item.size ||
            prev.hitCount != item.hitCount ||
            prev.missCount != item.missCount
        ) {
            bindMetaText(holder, item)
        }
        bindDisabledState(holder, item)
    }

    private fun bindMetaText(holder: Holder, item: RuleInfo) {
        val meta = StringBuilder(48)
        meta.append(item.proxy)
        if (item.size >= 0) {
            meta.append(" · ").append(item.size)
        }
        if (item.hitCount > 0L || item.missCount > 0L) {
            meta.append(" · ").append(context.getString(R.string.format_rule_stats, item.hitCount, item.missCount))
        }
        holder.metaView.text = meta.toString()
    }

    private fun bindDisabledState(holder: Holder, item: RuleInfo) {
        val alpha = if (item.disabled) 0.45f else 1.0f
        holder.payloadView.alpha = alpha
        holder.metaView.alpha = alpha
        if (holder.enableSwitch.isChecked != !item.disabled) {
            holder.enableSwitch.isChecked = !item.disabled
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.current = null
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = items.size

    private class RuleDiffCallback(
        private val oldList: List<RuleInfo>,
        private val newList: List<RuleInfo>,
    ) : DiffUtil.Callback() {
        override fun getOldListSize(): Int = oldList.size
        override fun getNewListSize(): Int = newList.size

        override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            return oldList[oldItemPosition].index == newList[newItemPosition].index
        }

        override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            return oldList[oldItemPosition] == newList[newItemPosition]
        }

        override fun getChangePayload(oldItemPosition: Int, newItemPosition: Int): Any? {
            val oldItem = oldList[oldItemPosition]
            val newItem = newList[newItemPosition]
            val sameStatic = oldItem.type == newItem.type &&
                oldItem.payload == newItem.payload &&
                oldItem.proxy == newItem.proxy &&
                oldItem.size == newItem.size
            return if (sameStatic) PAYLOAD_DISABLED_ONLY else null
        }
    }

    companion object {
        const val PAYLOAD_DISABLED_ONLY = "DISABLED_ONLY"

        fun calculateDiff(
            oldItems: List<RuleInfo>,
            newItems: List<RuleInfo>,
        ): DiffUtil.DiffResult {
            return DiffUtil.calculateDiff(RuleDiffCallback(oldItems, newItems), false)
        }
    }
}
