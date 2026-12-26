package com.github.kr328.clash.design.adapter

import android.view.ViewGroup
import androidx.core.view.children
import androidx.databinding.Observable
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.model.Proxy
import com.github.kr328.clash.design.BR
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.component.ProxyPageFactory
import com.github.kr328.clash.design.component.ProxyViewConfig
import com.github.kr328.clash.design.component.ProxyViewState
import com.github.kr328.clash.design.model.ProxyPageState
import com.github.kr328.clash.design.model.ProxyState
import com.github.kr328.clash.design.ui.Surface
import com.github.kr328.clash.design.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ProxyPageAdapter(
    private val surface: Surface,
    private val config: ProxyViewConfig,
    private val adapters: List<ProxyAdapter>,
    private val stateChanged: (Int) -> Unit,
) : RecyclerView.Adapter<ProxyPageFactory.Holder>() {
    private val factory = ProxyPageFactory(config)
    private var parent: RecyclerView? = null

    val states = List(adapters.size) { ProxyPageState() }

    suspend fun updateAdapter(
        position: Int,
        proxies: List<Proxy>,
        selectable: Boolean,
        parent: ProxyState,
        links: Map<String, ProxyState>
    ) {
        val states = withContext(Dispatchers.Default) {
            proxies.map {
                val link = if (it.isGroup) links[it.name] else null

                ProxyViewState(config, it, parent, link).apply {
                    update(true)
                }
            }
        }

        withContext(Dispatchers.Main.immediate) {
            val targetAdapter = adapters[position]
            targetAdapter.selectable = selectable
            if (!targetAdapter.hasObservers()) {
                // Detached offscreen page: assign dataset directly without dispatching RV notifications.
                targetAdapter.states = states
                return@withContext
            }

            val oldSize = targetAdapter.states.size
            val newSize = states.size
            targetAdapter.states = states

            when {
                oldSize == 0 && newSize > 0 ->
                    targetAdapter.notifyItemRangeInserted(0, newSize)
                oldSize > 0 && newSize == 0 ->
                    targetAdapter.notifyItemRangeRemoved(0, oldSize)
                oldSize == newSize ->
                    if (newSize > 0) targetAdapter.notifyItemRangeChanged(0, newSize)
                else -> {
                    targetAdapter.notifyItemRangeRemoved(0, oldSize)
                    targetAdapter.notifyItemRangeInserted(0, newSize)
                }
            }

            requestRedrawIfVisible(position)
        }
    }

    private fun requestRedrawIfVisible(position: Int) {
        val visibleRoot = parent?.firstVisibleView ?: return
        val holder = factory.fromRoot(visibleRoot)
        if (holder.recyclerView.position == position) {
            holder.recyclerView.invalidateChildren()
        }
    }

    fun requestRedrawVisible() {
        factory.fromRoot(parent?.firstVisibleView ?: return)
            .recyclerView.invalidateChildren()
    }

    fun onLayoutModeChanged() {
        factory.clearPool()
        parent?.children?.forEach { pageRoot ->
            val rv = factory.fromRoot(pageRoot).recyclerView
            applyPagePadding(rv)
            (rv.layoutManager as? GridLayoutManager)?.spanSizeLookup?.apply {
                invalidateSpanIndexCache()
                invalidateSpanGroupIndexCache()
            }
            rv.recycledViewPool.clear()
            rv.adapter?.let { it.notifyItemRangeChanged(0, it.itemCount) }
            rv.requestLayout()
        }
    }

    private fun applyPagePadding(rv: RecyclerView) {
        val toolbarHeight = config.context.getPixels(R.dimen.toolbar_height)
        val tabHeight = config.context.getPixels(R.dimen.tab_layout_height)
        val topPadding = if (config.proxyLine == 1) 0 else config.context.getPixels(R.dimen.proxy_layout_padding)
        val horizontalPadding = if (config.proxyLine == 1) 0 else config.context.getPixels(R.dimen.proxy_list_horizontal_padding)
        val bottomPadding = config.context.getPixels(R.dimen.proxy_list_bottom_padding)

        rv.setPaddingRelative(
            horizontalPadding,
            surface.insets.top + toolbarHeight + tabHeight + topPadding,
            horizontalPadding,
            surface.insets.bottom + bottomPadding,
        )
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ProxyPageFactory.Holder {
        val holder = factory.newInstance()

        applyPagePadding(holder.recyclerView)
        surface.addOnPropertyChangedCallback(object : Observable.OnPropertyChangedCallback() {
            override fun onPropertyChanged(sender: Observable?, propertyId: Int) {
                if (propertyId == BR.insets) {
                    applyPagePadding(holder.recyclerView)
                }
            }
        })
        holder.recyclerView.addScrolledToBottomObserver { view, bottom ->
            val position = view.position
            val state = states[position]

            if (state.bottom != bottom) {
                state.bottom = bottom

                stateChanged(position)
            }
        }

        return holder
    }

    override fun onBindViewHolder(holder: ProxyPageFactory.Holder, position: Int) {
        val adapter = adapters[position]

        states[position].bottom = false

        holder.recyclerView.apply {
            this.position = position
            this.swapAdapter(adapter, false)
        }
    }

    override fun getItemCount(): Int {
        return adapters.size
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        this.parent = recyclerView

        recyclerView.isFocusable = false
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        this.parent = null
    }


    private var RecyclerView.position: Int
        get() {
            return tag as? Int ?: -1
        }
        set(value) {
            tag = value
        }
}