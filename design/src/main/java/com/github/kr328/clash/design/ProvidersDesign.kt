package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import com.github.kr328.clash.core.model.Provider
import com.github.kr328.clash.design.adapter.ProviderAdapter
import com.github.kr328.clash.design.databinding.DesignProvidersBinding
import com.github.kr328.clash.design.util.*

class ProvidersDesign(
    context: Context,
    providers: List<Provider>,
) : Design<ProvidersDesign.Request>(context) {
    sealed class Request {
        object Scripts : Request()
        data class Update(val provider: Provider, val complete: (Boolean) -> Unit) : Request()
    }

    private val binding = DesignProvidersBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    private fun createAdapter(providers: List<Provider>): ProviderAdapter =
        ProviderAdapter(context, providers) { index, provider ->
            requestUpdate(index, provider)
        }

    private var adapter: ProviderAdapter = createAdapter(providers)

    private fun requestUpdate(index: Int, provider: Provider) {
        val current = adapter
        requests.trySend(Request.Update(provider) { success ->
            if (current === adapter) {
                if (success) current.notifyChanged(index) else current.notifyUpdated(index)
            }
        })
    }

    fun openScripts() { requests.trySend(Request.Scripts) }

    fun updateElapsed() = adapter.updateElapsed()

    fun setProviders(providers: List<Provider>) {
        binding.updateView.visibility = if (providers.any { it.vehicleType != Provider.VehicleType.Inline })
            View.VISIBLE else View.GONE
        if (adapter.states.map { it.provider } == providers) return
        adapter = createAdapter(providers)
        binding.recyclerList.adapter = adapter
    }

    init {
        binding.self = this

        binding.activityBarLayout.applyFrom(context)

        binding.recyclerList.bindAppBarElevation(binding.activityBarLayout)
        binding.recyclerList.applyLinearAdapter(context, adapter)
        setProviders(providers)
    }

    fun requestUpdateAll() {
        adapter.states.forEachIndexed { index, state ->
            if (!state.updating && state.provider.vehicleType != Provider.VehicleType.Inline) {
                state.updating = true
                requestUpdate(index, state.provider)
            }
        }
    }
}
