package com.github.kr328.clash.design.adapter

import android.content.Context
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.design.databinding.AdapterEditableTextMapBinding
import com.github.kr328.clash.design.util.layoutInflater

class EditableTextMapAdapter(
    private val context: Context,
    val values: MutableList<Pair<String, String>>,
) : RecyclerView.Adapter<EditableTextMapAdapter.Holder>() {
    class Holder(val binding: AdapterEditableTextMapBinding) : RecyclerView.ViewHolder(binding.root)

    fun addElement(value: Pair<String, String>) {
        notifyItemInserted(values.size)
        values.add(value)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(
            AdapterEditableTextMapBinding
                .inflate(context.layoutInflater, parent, false)
        )
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val current = values[position]

        holder.binding.keyView.text = current.first
        holder.binding.valueView.text = current.second
        holder.binding.deleteView.setOnClickListener {
            val index = values.indexOf(current)

            if (index >= 0) {
                values.removeAt(index)
                notifyItemRemoved(index)
            }
        }
    }

    override fun getItemCount(): Int {
        return values.size
    }
}