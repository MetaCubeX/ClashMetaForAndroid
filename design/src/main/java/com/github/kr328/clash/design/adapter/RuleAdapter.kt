package com.github.kr328.clash.design.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.model.Rule
import com.github.kr328.clash.design.databinding.AdapterRuleBinding
import com.github.kr328.clash.design.util.layoutInflater

class RuleAdapter(
    private val context: Context,
    private val open: (scope: Rule.Scope, name: String) -> Unit,
    private val copy: (Rule) -> Unit,
) : RecyclerView.Adapter<RuleAdapter.Holder>() {
    class Holder(val binding: AdapterRuleBinding) : RecyclerView.ViewHolder(binding.root)

    private var rules: List<IndexedValue<Rule>> = emptyList()

    /** Index of the highlighted rule, -1 for none. */
    private var highlighted: Int = -1

    // lists reach tens of thousands of rules, too many to diff
    @SuppressLint("NotifyDataSetChanged")
    fun submit(rules: List<IndexedValue<Rule>>) {
        this.rules = rules
        this.highlighted = -1

        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun highlight(index: Int) {
        highlighted = index

        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(AdapterRuleBinding.inflate(context.layoutInflater, parent, false))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val (index, rule) = rules[position]
        val reference = rule.reference()
        val binding = holder.binding

        binding.index = (index + 1).toString()
        binding.title = rule.payload.ifEmpty { rule.type }
        binding.subtitle = if (rule.payload.isEmpty()) "" else {
            (listOf(rule.type) + rule.params).filter { it.isNotEmpty() }.joinToString(" · ")
        }
        binding.target = rule.target
        binding.openable = reference != null
        binding.executePendingBindings()

        binding.root.isActivated = index == highlighted
        binding.root.setOnClickListener {
            if (reference != null)
                open(reference.first, reference.second)
        }
        binding.root.setOnLongClickListener {
            copy(rule)

            true
        }
        binding.root.isClickable = reference != null
        binding.root.isFocusable = reference != null
    }

    override fun getItemCount(): Int {
        return rules.size
    }

    /** The rule list this rule refers to, if any. */
    private fun Rule.reference(): Pair<Rule.Scope, String>? {
        return when {
            type == "RULE-SET" && payload.isNotEmpty() -> Rule.Scope.RuleProvider to payload
            type == "SUB-RULE" && target.isNotEmpty() -> Rule.Scope.SubRules to target
            else -> null
        }
    }
}

/** The rule as a line of a profile or rule provider. */
fun Rule.toLine(): String {
    return (listOf(type, payload, target) + params).filter { it.isNotEmpty() }.joinToString(",")
}
