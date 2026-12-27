package com.github.kr328.clash.design.adapter

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.model.ConnectionItem
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.formatByteSize
import com.github.kr328.clash.design.util.layoutInflater

class ConnectionAdapter(
    private val context: Context,
    private val onClick: (ConnectionItem) -> Unit,
    private val onClose: (ConnectionItem) -> Unit,
) : RecyclerView.Adapter<ConnectionAdapter.Holder>() {

    class Holder(root: View) : RecyclerView.ViewHolder(root) {
        val targetView: TextView = root.findViewById(R.id.target_view)
        val trafficView: TextView = root.findViewById(R.id.traffic_view)
        val metaView: TextView = root.findViewById(R.id.meta_view)
        val chainView: TextView = root.findViewById(R.id.chain_view)
        val closeView: ImageView = root.findViewById(R.id.close_view)
        var current: ConnectionItem? = null
    }

    var items: List<ConnectionItem> = emptyList()
        private set

    fun submit(newItems: List<ConnectionItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = context.layoutInflater.inflate(R.layout.adapter_connection, parent, false)
        val holder = Holder(view)
        view.setOnClickListener {
            holder.current?.let(onClick)
        }
        holder.closeView.setOnClickListener {
            holder.current?.let(onClose)
        }
        return holder
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.current = item

        holder.targetView.text = item.displayTarget
        holder.trafficView.text = "↑ ${formatByteSize(item.upload)}   ↓ ${formatByteSize(item.download)}"

        val metaBuilder = StringBuilder(48)
        if (item.network.isNotEmpty()) {
            metaBuilder.append(item.network.uppercase())
        }
        if (item.type.isNotEmpty()) {
            if (metaBuilder.isNotEmpty()) metaBuilder.append(" · ")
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
    }

    override fun getItemCount(): Int = items.size
}
