package com.github.kr328.clash

import com.github.kr328.clash.design.RulesDesign
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select

class RulesActivity : BaseActivity<RulesDesign>() {
    override suspend fun main() {
        val design = RulesDesign(this)
        setContentDesign(design)
        suspend fun refresh() = design.patchRules(
            if (clashRunning) runCatching { withClash { queryRules() } }.getOrDefault(emptyList())
            else emptyList()
        )
        refresh()
        while (isActive) {
            select<Unit> {
                events.onReceive {
                    if (it in setOf(Event.ActivityStart, Event.ClashStart, Event.ProfileLoaded, Event.ClashStop)) refresh()
                }
                design.requests.onReceive { refresh() }
            }
        }
    }
}
