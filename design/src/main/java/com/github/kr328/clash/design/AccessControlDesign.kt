package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import androidx.core.widget.addTextChangedListener
import com.github.kr328.clash.design.adapter.AppAdapter
import com.github.kr328.clash.design.component.AccessControlMenu
import com.github.kr328.clash.design.databinding.DesignAccessControlBinding
import com.github.kr328.clash.design.databinding.DialogSearchBinding
import com.github.kr328.clash.design.dialog.FullScreenDialog
import com.github.kr328.clash.design.model.AppInfo
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.design.util.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

class AccessControlDesign(
    context: Context,
    uiStore: UiStore,
    private val selected: MutableSet<String>,
) : Design<AccessControlDesign.Request>(context) {
    enum class Request {
        ReloadApps,
        SelectAll,
        SelectNone,
        SelectInvert,
        Import,
        Export,
    }

    private val binding = DesignAccessControlBinding
        .inflate(context.layoutInflater, context.root, false)

    private val adapter = AppAdapter(context, selected)

    private val menuDelegate = lazy {
        AccessControlMenu(context, binding.menuView, uiStore, requests)
    }
    private val menu: AccessControlMenu by menuDelegate

    private var searchDialogOpen = false
    private var activeSearchDialog: FullScreenDialog? = null

    val apps: List<AppInfo>
        get() = adapter.apps

    override val root: View
        get() = binding.root

    suspend fun patchApps(apps: List<AppInfo>) {
        adapter.swapDataSet(adapter::apps, apps, false)
    }

    suspend fun rebindAll() {
        withContext(Dispatchers.Main) {
            adapter.rebindAll()
        }
    }

    init {
        binding.self = this

        binding.activityBarLayout.applyFrom(context)

        binding.mainList.recyclerList.also {
            it.bindAppBarElevation(binding.activityBarLayout)
            it.applyLinearAdapter(context, adapter)
        }

        binding.menuView.setOnClickListener {
            if (isContextAlive) {
                menu.show()
            }
        }

        binding.searchView.setOnClickListener {
            if (searchDialogOpen || !isContextAlive) return@setOnClickListener
            searchDialogOpen = true
            launch(Dispatchers.Main.immediate) {
                try {
                    requestSearch()
                } finally {
                    searchDialogOpen = false
                    if (isContextAlive) {
                        withContext(NonCancellable) {
                            rebindAll()
                        }
                    }
                }
            }
        }

        registerCleanup {
            if (menuDelegate.isInitialized()) {
                menu.dismiss()
            }
            activeSearchDialog?.dismiss()
            activeSearchDialog = null
        }
    }

    private suspend fun requestSearch() {
        withContext(Dispatchers.Main.immediate) {
            if (!isContextAlive) return@withContext
            coroutineScope {
                val binding = DialogSearchBinding
                    .inflate(context.layoutInflater, context.root, false)
                val adapter = AppAdapter(context, selected)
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
                    if (activeSearchDialog === dialog) {
                        activeSearchDialog = null
                    }
                    cancel()
                }

                dialog.setOnShowListener {
                    binding.keywordView.requestTextInput()
                }

                activeSearchDialog = dialog
                dialog.show()

                try {
                    while (isActive) {
                        filter.receive()

                        val keyword = binding.keywordView.text?.toString() ?: ""
                        val sourceApps = this@AccessControlDesign.apps

                        val apps: List<AppInfo> = if (keyword.isEmpty()) {
                            emptyList()
                        } else {
                            withContext(Dispatchers.Default) {
                                sourceApps.filter {
                                    it.label.contains(keyword, ignoreCase = true) ||
                                            it.packageName.contains(keyword, ignoreCase = true)
                                }
                            }
                        }

                        adapter.patchDataSet(adapter::apps, apps, false, AppInfo::packageName)

                        delay(200)
                    }
                } finally {
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        if (activeSearchDialog === dialog) {
                            activeSearchDialog = null
                        }
                        if (dialog.isShowing) {
                            dialog.dismiss()
                        }
                    }
                }
            }
        }
    }
}