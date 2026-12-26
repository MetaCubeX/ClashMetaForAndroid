package com.github.kr328.clash.design.component

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.design.view.VerticalScrollableHost

class ProxyPageFactory(private val config: ProxyViewConfig) {
    class Holder(
        val recyclerView: RecyclerView,
        val root: View,
    ) : RecyclerView.ViewHolder(root)

    private val childrenPool = RecyclerView.RecycledViewPool().apply {
        setMaxRecycledViews(0, 64)
    }

    fun clearPool() {
        childrenPool.clear()
    }

    fun newInstance(): Holder {
        // Parent CoordinatorLayout already draws opaque windowBackground; skipping a second
        // full-screen background here removes 1 full-screen GPU overdraw pass per frame.
        val root = VerticalScrollableHost(config.context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val recyclerView = RecyclerView(config.context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        root.addView(recyclerView)

        recyclerView.apply {
            layoutManager = GridLayoutManager(config.context, 6).apply {
                initialPrefetchItemCount = 12
                spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    init {
                        isSpanIndexCacheEnabled = true
                        isSpanGroupIndexCacheEnabled = true
                    }

                    override fun getSpanSize(position: Int): Int {
                        return when (config.proxyLine) {
                            1 -> 6
                            2 -> 3
                            3 -> 2
                            else -> 3
                        }
                    }
                }
            }

            setRecycledViewPool(childrenPool)
            setItemViewCacheSize(12)
            setHasFixedSize(true)
            itemAnimator = null

            clipToPadding = false
        }

        return Holder(recyclerView, root).apply {
            root.tag = this
        }
    }

    fun fromRoot(root: View): Holder {
        return root.tag!! as Holder
    }
}