package com.github.kr328.clash.design.adapter

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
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

    fun submit(newItems: List<RuleInfo>) {
        items = newItems
        notifyDataSetChanged()
    }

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
        holder.payloadView.alpha = if (item.disabled) 0.45f else 1.0f

        val meta = StringBuilder(48)
        meta.append(item.proxy)
        if (item.size >= 0) {
            meta.append(" · ").append(item.size)
        }
        if (item.hitCount > 0L || item.missCount > 0L) {
            meta.append(" · ").append(context.getString(R.string.format_rule_stats, item.hitCount, item.missCount))
        }
        holder.metaView.text = meta.toString()
        holder.metaView.alpha = if (item.disabled) 0.45f else 1.0f

        holder.enableSwitch.isChecked = !item.disabled
        holder.binding = false
    }

    override fun getItemCount(): Int = items.size
}
