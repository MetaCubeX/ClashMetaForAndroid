package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.DividerItemDecoration
import com.github.kr328.clash.core.model.RuleInfo
import com.github.kr328.clash.design.adapter.RuleAdapter
import com.github.kr328.clash.design.databinding.DesignRulesBinding
import com.github.kr328.clash.design.util.*
import kotlinx.coroutines.*

class RulesDesign(context: Context) : Design<RulesDesign.Request>(context) {
    sealed class Request {
        object Refresh : Request()
        data class SetDisabled(val index: Int, val disabled: Boolean) : Request()
    }

    private val binding = DesignRulesBinding.inflate(context.layoutInflater, context.root, false)
    override val root: View get() = binding.root

    private var allRules: List<RuleInfo> = emptyList()
    private var query = ""; private var filterGeneration = 0L; private var filterJob: Job? = null; private var cleanedUp = false
    private val adapter = RuleAdapter(context) { item, disabled -> requests.trySend(Request.SetDisabled(item.index, disabled)) }

    init {
        binding.self = this
        binding.activityBarLayout.applyFrom(context)
        binding.recyclerView.setupFastList(adapter, binding.activityBarLayout)
        binding.recyclerView.addItemDecoration(DividerItemDecoration(context, DividerItemDecoration.VERTICAL))
        binding.searchInput.doAfterTextChanged {
            val next = it?.toString()?.trim().orEmpty()
            if (next != query) { query = next; applyFilter() }
        }
        doOnDestroyMain(::cleanup)
    }

    private fun cleanup() {
        if (cleanedUp) return; cleanedUp = true
        filterJob?.cancel(); filterJob = null; allRules = emptyList()
        binding.recyclerView.adapter = null; adapter.clear()
    }

    suspend fun patchRules(rules: List<RuleInfo>) = filterAndApply(rules)

    suspend fun rebindRule(index: Int) = withContext(Dispatchers.Main.immediate) {
        if (!cleanedUp) adapter.notifyRuleStateRebind(index)
    }

    fun toggleSearch() = binding.searchInput.setSearchVisible(binding.searchInput.visibility != View.VISIBLE)
    fun requestRefresh() { requests.trySend(Request.Refresh) }

    private fun applyFilter() {
        if (cleanedUp) return
        filterJob?.cancel()
        filterJob = launch(Dispatchers.Main.immediate) { filterAndApply(null) }
    }

    private suspend fun filterAndApply(newRules: List<RuleInfo>?) {
        val state = withContext(Dispatchers.Main.immediate) {
            if (cleanedUp) return@withContext null
            if (newRules != null) { allRules = newRules; filterJob?.cancel(); filterJob = null }
            Triple(++filterGeneration, allRules, query to adapter.items)
        } ?: return

        val (gen, source, qAndOld) = state; val (q, oldDisplayed) = qAndOld
        val (filtered, diffResult) = withContext(Dispatchers.Default) {
            val list = if (q.isEmpty()) source else source.filter {
                it.type.contains(q, true) || it.payload.contains(q, true) || it.proxy.contains(q, true)
            }
            list to RuleAdapter.calculateDiff(oldDisplayed, list)
        }

        withContext(Dispatchers.Main.immediate) {
            if (cleanedUp || gen != filterGeneration) return@withContext
            if (adapter.items === oldDisplayed) {
                adapter.applyDiff(filtered, diffResult)
                binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            } else applyFilter()
        }
    }
}
