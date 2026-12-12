package com.github.kr328.clash

import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.design.LandingProxySettingsDesign
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.sendOverrideChanged
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

class LandingProxySettingsActivity : BaseActivity<LandingProxySettingsDesign>() {
    override suspend fun main() {
        val store = ServiceStore(this)
        val initial = withContext(Dispatchers.IO) { store.landingProxyJson() }

        val design = LandingProxySettingsDesign(this, store)

        setContentDesign(design)

        design.reload()

        defer {
            val changed = withContext(Dispatchers.IO) { store.landingProxyJson() } != initial

            // reload the running profile; a preview picks the change up on its next load
            if (changed && clashRunning) {
                sendOverrideChanged()
            }
        }

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    if (it == Event.ActivityStart) {
                        design.reload()
                    }
                }
                design.requests.onReceive {
                    when (it) {
                        LandingProxySettingsDesign.Request.PickFrontGroup -> {
                            design.requestFrontGroup(queryGroupNames())
                        }
                        LandingProxySettingsDesign.Request.Add -> {
                            startActivity(LandingProxyEditActivity::class.intent)
                        }
                        is LandingProxySettingsDesign.Request.Edit -> {
                            startActivity(
                                LandingProxyEditActivity::class.intent
                                    .putExtra(LandingProxyEditActivity.EXTRA_ID, it.id)
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun queryGroupNames(): List<String> {
        return try {
            withClash {
                if (preparePreview() != null) {
                    return@withClash emptyList()
                }

                try {
                    queryProxyGroupNames(false).filter { it != "GLOBAL" }
                } finally {
                    releasePreview()
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
