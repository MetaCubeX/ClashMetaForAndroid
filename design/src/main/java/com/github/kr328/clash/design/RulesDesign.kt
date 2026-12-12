package com.github.kr328.clash.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.View
import android.widget.Toast
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.getSystemService
import androidx.core.widget.addTextChangedListener
import androidx.recyclerview.widget.LinearLayoutManager
import com.github.kr328.clash.core.model.Rule
import com.github.kr328.clash.core.model.RuleMatch
import com.github.kr328.clash.design.adapter.RuleAdapter
import com.github.kr328.clash.design.adapter.toLine
import com.github.kr328.clash.design.databinding.DesignRulesBinding
import com.github.kr328.clash.design.databinding.DialogSearchBinding
import com.github.kr328.clash.design.dialog.FullScreenDialog
import com.github.kr328.clash.design.dialog.requestModelTextInput
import com.github.kr328.clash.design.util.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/**
 * @param testable whether rules can be tested against a domain or IP.
 * @param effectiveAvailable whether app settings change the rules, so they
 * can be shown as loading applies them.
 */
class RulesDesign(
    context: Context,
    private val testable: Boolean,
    private val effectiveAvailable: Boolean,
    private var effective: Boolean,
) : Design<RulesDesign.Request>(context) {
    sealed class Request {
        data class Open(val scope: Rule.Scope, val name: String) : Request()
        data class Match(val target: String) : Request()
        data class Effective(val enabled: Boolean) : Request()
    }

    private val binding = DesignRulesBinding
        .inflate(context.layoutInflater, context.root, false)

    private val adapter = RuleAdapter(context, ::requestOpen, ::copy)

    private var rules: List<IndexedValue<Rule>> = emptyList()

    override val root: View
        get() = binding.root

    suspend fun patchRules(rules: List<Rule>) {
        val indexed = withContext(Dispatchers.Default) {
            rules.withIndex().toList()
        }

        withContext(Dispatchers.Main) {
            this@RulesDesign.rules = indexed

            adapter.submit(indexed)

            binding.loading = false
            binding.searchable = indexed.isNotEmpty()
            binding.message = if (indexed.isEmpty()) context.getString(R.string.no_rules) else null
        }
    }

    suspend fun showLoading() {
        withContext(Dispatchers.Main) {
            binding.loading = true
            binding.message = null
        }
    }

    suspend fun showMessage(message: String) {
        withContext(Dispatchers.Main) {
            rules = emptyList()

            adapter.submit(emptyList())

            binding.loading = false
            binding.searchable = false
            binding.message = message
        }
    }

    suspend fun showMatch(target: String, match: RuleMatch) {
        withContext(Dispatchers.Main) {
            val rule = rules.getOrNull(match.index)?.value

            adapter.highlight(match.index)

            if (rule != null) {
                (binding.mainList.recyclerList.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(match.index, 0)
            }

            val line = if (rule != null)
                "#${match.index + 1}  ${rule.toLine()}"
            else
                context.getString(R.string.no_rule_matched)

            val message = buildString {
                append(context.getString(R.string.match_result, match.target, line))

                if (match.incomplete) {
                    append("\n\n")
                    append(context.getString(R.string.match_incomplete))
                }
            }

            MaterialAlertDialogBuilder(context)
                .setTitle(target)
                .setMessage(message)
                .setPositiveButton(R.string.ok) { _, _ -> }
                .show()
        }
    }

    init {
        binding.self = this
        binding.loading = true
        binding.menu = testable

        binding.activityBarLayout.applyFrom(context)

        binding.mainList.recyclerList.also {
            it.bindAppBarElevation(binding.activityBarLayout)
            it.applyLinearAdapter(context, adapter)
        }

        binding.searchView.setOnClickListener {
            launch(Dispatchers.Main) {
                requestSearch()
            }
        }

        binding.menuView.setOnClickListener {
            showMenu()
        }
    }

    private fun showMenu() {
        val popup = PopupMenu(context, binding.menuView)

        popup.menuInflater.inflate(R.menu.menu_rules, popup.menu)

        popup.menu.findItem(R.id.effective_rules).apply {
            isVisible = effectiveAvailable
            isChecked = effective
        }

        popup.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.test_match -> launch(Dispatchers.Main) {
                    requestMatch()
                }
                R.id.effective_rules -> {
                    effective = !effective

                    requests.trySend(Request.Effective(effective))
                }
            }

            true
        }

        popup.show()
    }

    private suspend fun requestMatch() {
        val target = context.requestModelTextInput(
            initial = "",
            title = context.getText(R.string.test_match),
            hint = context.getText(R.string.domain_or_ip),
        ).trim()

        if (target.isNotEmpty())
            requests.trySend(Request.Match(target))
    }

    private fun requestOpen(scope: Rule.Scope, name: String) {
        requests.trySend(Request.Open(scope, name))
    }

    private fun copy(rule: Rule) {
        val line = rule.toLine()

        context.getSystemService<ClipboardManager>()
            ?.setPrimaryClip(ClipData.newPlainText(line, line))

        // the system confirms copies itself since Android 13
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
            Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private suspend fun requestSearch() {
        coroutineScope {
            val binding = DialogSearchBinding
                .inflate(context.layoutInflater, context.root, false)
            val adapter = RuleAdapter(context, ::requestOpen, ::copy)
            val dialog = FullScreenDialog(context)
            val filter = Channel<Unit>(Channel.CONFLATED)

            dialog.setContentView(binding.root)

            binding.surface = dialog.surface
            binding.mainList.applyLinearAdapter(context, adapter)
            binding.keywordView.addTextChangedListener {
                filter.trySend(Unit)
            }
            binding.closeView.setOnClickListener {
                dialog.dismiss()
            }

            dialog.setOnDismissListener {
                cancel()
            }

            dialog.setOnShowListener {
                binding.keywordView.requestTextInput()
            }

            dialog.show()

            while (isActive) {
                filter.receive()

                val keyword = binding.keywordView.text?.toString()?.trim().orEmpty()

                val result = if (keyword.isEmpty()) {
                    emptyList()
                } else {
                    withContext(Dispatchers.Default) {
                        rules.filter { (_, rule) ->
                            rule.payload.contains(keyword, ignoreCase = true) ||
                                    rule.target.contains(keyword, ignoreCase = true) ||
                                    rule.type.contains(keyword, ignoreCase = true)
                        }
                    }
                }

                adapter.submit(result)

                delay(200)
            }
        }
    }
}
