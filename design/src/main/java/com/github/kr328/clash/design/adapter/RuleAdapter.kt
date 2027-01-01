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

class RuleAdapter(
    private val context: Context,
) : RecyclerView.Adapter<RuleAdapter.Holder>() {

    class Holder(root: View) : RecyclerView.ViewHolder(root) {
        val payloadView: TextView = root.findViewById(R.id.payload_view)
        val metaView: TextView = root.findViewById(R.id.meta_view)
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
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.payloadView.text = if (item.payload.isBlank()) {
            "#${item.index + 1} ${item.type}"
        } else {
            "#${item.index + 1} ${item.type}, ${item.payload}"
        }
        holder.metaView.text = item.proxy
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
    }

    companion object {
        fun calculateDiff(
            oldItems: List<RuleInfo>,
            newItems: List<RuleInfo>,
        ): DiffUtil.DiffResult {
            return DiffUtil.calculateDiff(RuleDiffCallback(oldItems, newItems), false)
        }
    }
}
