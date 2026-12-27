package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import com.github.kr328.clash.core.model.RuleInfo
import com.github.kr328.clash.design.adapter.RuleAdapter
import com.github.kr328.clash.design.databinding.DesignRulesBinding
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class RulesDesign(context: Context) : Design<RulesDesign.Request>(context) {
    sealed class Request {
        object Refresh : Request()
        data class SetDisabled(val index: Int, val disabled: Boolean) : Request()
    }

    private val binding = DesignRulesBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    private var allRules: List<RuleInfo> = emptyList()
    private var query: String = ""

    private val adapter = RuleAdapter(context) { item, disabled ->
        requests.trySend(Request.SetDisabled(item.index, disabled))
    }

    init {
        binding.self = this
        binding.activityBarLayout.applyFrom(context)

        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@RulesDesign.adapter
            itemAnimator = null
            addItemDecoration(DividerItemDecoration(context, DividerItemDecoration.VERTICAL))
            bindAppBarElevation(binding.activityBarLayout)
        }

        binding.searchInput.doAfterTextChanged {
            query = it?.toString()?.trim().orEmpty()
            applyFilter()
        }
    }

    suspend fun patchRules(rules: List<RuleInfo>) {
        withContext(Dispatchers.Main.immediate) {
            allRules = rules
            applyFilter()
        }
    }

    suspend fun rebindRules() {
        withContext(Dispatchers.Main.immediate) {
            applyFilter()
        }
    }

    fun toggleSearch() {
        val visible = binding.searchInput.visibility == View.VISIBLE
        if (visible) {
            binding.searchInput.setText("")
            binding.searchInput.visibility = View.GONE
        } else {
            binding.searchInput.visibility = View.VISIBLE
            binding.searchInput.requestFocus()
        }
    }

    fun requestRefresh() {
        requests.trySend(Request.Refresh)
    }

    private fun applyFilter() {
        val q = query
        val filtered = if (q.isEmpty()) {
            allRules
        } else {
            allRules.filter { r ->
                r.type.contains(q, ignoreCase = true) ||
                    r.payload.contains(q, ignoreCase = true) ||
                    r.proxy.contains(q, ignoreCase = true)
            }
        }
        adapter.submit(filtered)
        binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }
}
