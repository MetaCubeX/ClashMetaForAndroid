package com.github.kr328.clash.design.adapter

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.common.compat.foreground
import com.github.kr328.clash.design.databinding.AdapterAppBinding
import com.github.kr328.clash.design.model.AppInfo
import com.github.kr328.clash.design.util.layoutInflater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppAdapter(
    private val context: Context,
    private val selected: MutableSet<String>,
    private val scope: CoroutineScope? = null,
) : RecyclerView.Adapter<AppAdapter.Holder>() {
    class Holder(val binding: AdapterAppBinding) : RecyclerView.ViewHolder(binding.root) {
        var iconJob: Job? = null
    }

    private val packageManager = context.packageManager

    var apps: List<AppInfo> = emptyList()

    fun rebindAll() {
        notifyItemRangeChanged(0, itemCount)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = AdapterAppBinding.inflate(context.layoutInflater, parent, false)
        val holder = Holder(binding)
        binding.root.setOnClickListener {
            val app = binding.app ?: return@setOnClickListener
            if (binding.selected) {
                selected.remove(app.packageName)
                binding.selected = false
            } else {
                selected.add(app.packageName)
                binding.selected = true
            }
        }
        return holder
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val current = apps[position]
        holder.iconJob?.cancel()
        holder.iconJob = null

        holder.binding.app = current
        holder.binding.selected = current.packageName in selected
        holder.binding.executePendingBindings()

        val pkg = current.packageName
        val readyIcon = current.icon ?: iconCache.get(pkg)
        if (readyIcon != null) {
            holder.binding.iconView.background = readyIcon
            return
        }

        holder.binding.iconView.background = null
        val loaderScope = scope ?: return
        holder.iconJob = loaderScope.launch(Dispatchers.IO) {
            val loaded = try {
                packageManager.getApplicationIcon(pkg).foreground()
            } catch (_: Exception) {
                null
            } ?: return@launch

            iconCache.put(pkg, loaded)

            withContext(Dispatchers.Main.immediate) {
                if (holder.binding.app?.packageName == pkg) {
                    holder.binding.iconView.background = loaded
                }
            }
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.iconJob?.cancel()
        holder.iconJob = null
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int {
        return apps.size
    }

    companion object {
        private val iconCache = LruCache<String, Drawable>(160)
    }
}