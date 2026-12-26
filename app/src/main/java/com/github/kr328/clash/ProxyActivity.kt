package com.github.kr328.clash

import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.design.ProxyDesign
import com.github.kr328.clash.design.model.ProxyState
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class ProxyActivity : BaseActivity<ProxyDesign>() {
    override suspend fun main() {
        val (mode, names) = withClash {
            queryOverride(Clash.OverrideSlot.Session).mode to
                queryProxyGroupNames(uiStore.proxyExcludeNotSelectable)
        }
        val states = List(names.size) { ProxyState("?") }
        val unorderedStates = names.indices.associate { names[it] to states[it] }
        val reloadLock = Semaphore(2)
        var pendingRedrawJob: Job? = null

        val design = ProxyDesign(
            this,
            mode,
            names,
            uiStore
        )

        setContentDesign(design)

        fun scheduleVisibleRedraw() {
            if (pendingRedrawJob?.isActive == true) return
            pendingRedrawJob = launch {
                delay(48)
                design.requestRedrawVisible()
            }
        }

        suspend fun reloadGroup(index: Int, refreshVisibleOnFinish: Boolean) {
            val group = reloadLock.withPermit {
                withClash {
                    queryProxyGroup(names[index], uiStore.proxySort)
                }
            }
            val state = states[index]
            val changed = state.now != group.now
            state.now = group.now

            design.updateGroup(
                index,
                group.proxies,
                group.type == "Selector",
                state,
                unorderedStates
            )

            // Coalesce visible-page subtitle redraws when linked child groups finish loading.
            if (refreshVisibleOnFinish && changed && index != design.currentGroupIndex) {
                scheduleVisibleRedraw()
            }
        }

        design.requests.send(ProxyDesign.Request.ReloadAll)

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ProfileLoaded -> {
                            val newNames = withClash {
                                queryProxyGroupNames(uiStore.proxyExcludeNotSelectable)
                            }

                            if (newNames != names) {
                                recreateOnce()
                            }
                        }
                        else -> Unit
                    }
                }
                design.requests.onReceive {
                    when (it) {
                        ProxyDesign.Request.ReLaunch -> {
                            recreateOnce()
                        }
                        ProxyDesign.Request.ReloadAll -> {
                            if (names.isEmpty()) return@onReceive

                            // Load the visible page first so frame 1 paints immediately, then
                            // gently stream adjacent and offscreen groups without flooding Main.
                            launch {
                                val current = design.currentGroupIndex.coerceIn(0, names.lastIndex)
                                reloadGroup(current, refreshVisibleOnFinish = false)

                                val remaining = names.indices
                                    .filter { idx -> idx != current }
                                    .sortedBy { idx -> kotlin.math.abs(idx - current) }

                                for (idx in remaining) {
                                    launch {
                                        reloadGroup(idx, refreshVisibleOnFinish = true)
                                    }
                                }
                            }
                        }
                        is ProxyDesign.Request.Reload -> {
                            launch {
                                reloadGroup(it.index, refreshVisibleOnFinish = true)
                            }
                        }
                        is ProxyDesign.Request.Select -> {
                            val prev = states[it.index].now
                            if (prev == it.name) return@onReceive

                            // Optimistic UI update for 0ms 120Hz selection feedback.
                            states[it.index].now = it.name
                            design.requestRedrawVisible()

                            launch {
                                val applied = withClash {
                                    patchSelector(names[it.index], it.name)
                                }
                                if (!applied && states[it.index].now == it.name) {
                                    states[it.index].now = prev
                                    design.requestRedrawVisible()
                                }
                            }
                        }
                        is ProxyDesign.Request.UrlTest -> {
                            launch {
                                withClash {
                                    healthCheck(names[it.index])
                                }

                                design.requests.send(ProxyDesign.Request.Reload(it.index))
                            }
                        }
                        is ProxyDesign.Request.PatchMode -> {
                            design.showModeSwitchTips()

                            withClash {
                                val o = queryOverride(Clash.OverrideSlot.Session)

                                o.mode = it.mode

                                patchOverride(Clash.OverrideSlot.Session, o)
                            }
                        }
                    }
                }
            }
        }
    }
}