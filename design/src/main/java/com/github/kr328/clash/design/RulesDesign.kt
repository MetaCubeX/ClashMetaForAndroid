package com.github.kr328.clash.design

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.model.Rule
import com.github.kr328.clash.design.databinding.DesignSearchableListBinding
import com.github.kr328.clash.design.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RulesDesign(context: Context) : Design<RulesDesign.Request>(context) {
    enum class Request { Refresh }

    private val binding = DesignSearchableListBinding.inflate(context.layoutInflater, context.root, false)
    private val adapter = RuleAdapter()
    private var allRules: List<Rule> = emptyList()
    private var query = ""
    override val root: View get() = binding.root

    init {
        binding.self = this
        binding.activityBarLayout.applyFrom(context)
        binding.recyclerList.applyLinearAdapter(context, adapter)
        binding.recyclerList.bindAppBarElevation(binding.activityBarLayout)
        binding.activityBarLayout.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (binding.recyclerList.paddingTop != v.height) {
                binding.recyclerList.setPaddingRelative(0, v.height, 0, binding.recyclerList.paddingBottom)
            }
        }
        binding.actionView.setImageResource(R.drawable.ic_baseline_sync)
        binding.actionView.contentDescription = context.getString(R.string.update)
        binding.actionView.setOnClickListener { requests.trySend(Request.Refresh) }
        binding.searchView.setOnClickListener {
            val show = binding.searchInput.visibility != View.VISIBLE
            binding.searchInput.visibility = if (show) View.VISIBLE else View.GONE
            if (!show) binding.searchInput.setText("") else binding.searchInput.requestFocus()
        }
        binding.searchInput.doAfterTextChanged {
            query = it?.toString()?.trim().orEmpty()
            launch { applyFilter() }
        }
    }

    suspend fun patchRules(rules: List<Rule>) { allRules = rules; applyFilter() }

    private suspend fun applyFilter() {
        val q = query
        val filtered = withContext(Dispatchers.Default) {
            if (q.isEmpty()) allRules else allRules.filter { r ->
                r.type.contains(q, true) || r.payload.contains(q, true) || r.proxy.contains(q, true)
            }
        }
        adapter.swapDataSet(adapter::items, filtered, compareEquals = false)
        withContext(Dispatchers.Main) {
            binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            binding.summaryView.visibility = View.VISIBLE
            binding.summaryView.text = if (q.isEmpty()) context.getString(R.string.format_rules_count, allRules.size)
            else context.getString(R.string.format_rules_filtered, filtered.size, allRules.size)
        }
    }

    private class RuleAdapter : RecyclerView.Adapter<RuleAdapter.Holder>() {
        var items: List<Rule> = emptyList()
        class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val type: TextView = v.findViewById(R.id.type_view)
            val proxy: TextView = v.findViewById(R.id.proxy_view)
            val payload: TextView = v.findViewById(R.id.payload_view)
        }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            Holder(LayoutInflater.from(p.context).inflate(R.layout.adapter_rule, p, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(h: Holder, pos: Int) {
            val r = items[pos]
            h.type.text = r.type; h.proxy.text = r.proxy; h.payload.text = r.payload
            h.payload.visibility = if (r.payload.isEmpty()) View.GONE else View.VISIBLE
        }
    }
}
