package com.github.kr328.clash

import com.github.kr328.clash.design.LandingProxyEditDesign
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.service.model.LandingProxyEntry
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.util.*

class LandingProxyEditActivity : BaseActivity<LandingProxyEditDesign>() {
    private var original: LandingProxyEntry? = null

    override suspend fun main() {
        val store = ServiceStore(this)
        val id = intent.getStringExtra(EXTRA_ID)

        val existing = if (id == null) null else withContext(Dispatchers.IO) {
            store.landingProxies.find { it.id == id }
        }

        if (id != null && existing == null)
            return finish()

        val initial = existing ?: LandingProxyEntry(id = UUID.randomUUID().toString())

        original = initial

        val design = LandingProxyEditDesign(this, initial, isNew = existing == null)

        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive {

                }
                design.requests.onReceive {
                    when (it) {
                        LandingProxyEditDesign.Request.Save -> {
                            val entry = design.entry

                            if (!entry.isComplete) {
                                design.showToast(R.string.landing_proxy_incomplete, ToastDuration.Long)
                            } else {
                                withContext(Dispatchers.IO) {
                                    val entries = store.landingProxies

                                    store.landingProxies =
                                        if (entries.any { e -> e.id == entry.id })
                                            entries.map { e -> if (e.id == entry.id) entry else e }
                                        else
                                            entries + entry
                                }

                                finish()
                            }
                        }
                        LandingProxyEditDesign.Request.Delete -> {
                            if (design.requestDelete()) {
                                withContext(Dispatchers.IO) {
                                    store.landingProxies = store.landingProxies.filter { e -> e.id != initial.id }

                                    if (store.landingActive == initial.id)
                                        store.landingActive = null
                                }

                                finish()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onBackPressed() {
        design?.apply {
            launch {
                if (entry == original || requestExitWithoutSaving())
                    finish()
            }
        } ?: return super.onBackPressed()
    }

    companion object {
        const val EXTRA_ID = "landing_proxy_id"
    }
}
