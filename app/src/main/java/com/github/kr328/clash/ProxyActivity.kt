package com.github.kr328.clash

import android.content.ComponentCallbacks2
import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.design.ProxyDesign
import com.github.kr328.clash.design.model.ProxyState
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.util.withClash
import com.github.kr328.clash.design.R as DesignR
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class ProxyActivity : BaseActivity<ProxyDesign>() {
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            design?.trimMemory()
        }
    }

    override suspend fun main() {
        val mode = withClash { queryOverride(Clash.OverrideSlot.Session).mode }
        val names = withClash { queryProxyGroupNames(uiStore.proxyExcludeNotSelectable) }
        val states = List(names.size) { ProxyState("?") }
        val unorderedStates = names.indices.map { names[it] to states[it] }.toMap()
        val selectGenerations = IntArray(names.size)
        val reloadLock = Semaphore(10)
        var hasStopped = false

        val design = ProxyDesign(
            this,
            mode,
            names,
            uiStore
        )

        setContentDesign(design)

        suspend fun reloadGroup(index: Int) {
            val expectedGen = selectGenerations[index]
            val group = reloadLock.withPermit {
                withClash {
                    queryProxyGroup(names[index], uiStore.proxySort)
                }
            }
            val state = states[index]
            val resolvedNow = if (selectGenerations[index] == expectedGen) group.now else state.now
            state.now = resolvedNow

            design.updateGroup(
                index,
                group.proxies,
                group.type == "Selector",
                state,
                unorderedStates
            )
        }

        design.requests.send(ProxyDesign.Request.ReloadAll)

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ActivityStop -> {
                            hasStopped = true
                        }
                        Event.ActivityStart -> {
                            if (hasStopped) {
                                hasStopped = false
                                if (!clashRunning) {
                                    finish()
                                } else if (names.isNotEmpty()) {
                                    design.requests.trySend(ProxyDesign.Request.ReloadAll)
                                }
                            }
                        }
                        Event.ClashStop -> {
                            finish()
                        }
                        Event.ProfileLoaded -> {
                            val newNames = try {
                                withClash {
                                    queryProxyGroupNames(uiStore.proxyExcludeNotSelectable)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                return@onReceive
                            }

                            if (newNames != names) {
                                startActivity(ProxyActivity::class.intent)

                                finish()
                            }
                        }
                        else -> Unit
                    }
                }
                design.requests.onReceive {
                    when (it) {
                        ProxyDesign.Request.ReLaunch -> {
                            startActivity(ProxyActivity::class.intent)

                            finish()
                        }
                        ProxyDesign.Request.ReloadAll -> {
                            if (names.isEmpty()) return@onReceive

                            names.indices.forEach { idx ->
                                design.requests.trySend(ProxyDesign.Request.Reload(idx))
                            }
                        }
                        is ProxyDesign.Request.Reload -> {
                            launch {
                                try {
                                    reloadGroup(it.index)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                }
                            }
                        }
                        is ProxyDesign.Request.Select -> {
                            val prev = states[it.index].now
                            if (prev == it.name) return@onReceive

                            val gen = ++selectGenerations[it.index]
                            states[it.index].now = it.name
                            design.requestRedrawVisible()

                            launch {
                                val applied = try {
                                    withClash {
                                        patchSelector(names[it.index], it.name)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    false
                                }
                                if (!applied && selectGenerations[it.index] == gen) {
                                    states[it.index].now = prev
                                    design.requestRedrawVisible()
                                }
                            }
                        }
                        is ProxyDesign.Request.UrlTest -> {
                            launch {
                                try {
                                    withClash {
                                        healthCheck(names[it.index])
                                    }

                                    reloadGroup(it.index)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    design.showToast(
                                        e.message ?: getString(DesignR.string.error),
                                        ToastDuration.Short
                                    )
                                } finally {
                                    design.finishUrlTesting(it.index)
                                }
                            }
                        }
                        is ProxyDesign.Request.PatchMode -> {
                            design.showModeSwitchTips()

                            try {
                                withClash {
                                    val o = queryOverride(Clash.OverrideSlot.Session)

                                    o.mode = it.mode

                                    patchOverride(Clash.OverrideSlot.Session, o)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                design.showToast(
                                    e.message ?: getString(DesignR.string.error),
                                    ToastDuration.Short
                                )
                            }
                        }
                        ProxyDesign.Request.UnfixCurrent -> {
                            if (names.isEmpty()) return@onReceive
                            val idx = design.currentGroupIndex.coerceIn(0, names.lastIndex)
                            val groupName = names[idx]
                            launch {
                                try {
                                    val unfixed = withClash { unfixProxy(groupName) }
                                    if (unfixed) {
                                        selectGenerations[idx]++
                                        design.showToast(
                                            getString(DesignR.string.unfix_proxy_done, groupName),
                                            ToastDuration.Short
                                        )
                                        reloadGroup(idx)
                                    } else {
                                        design.showToast(
                                            DesignR.string.unfix_proxy_not_applicable,
                                            ToastDuration.Short
                                        )
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    design.showToast(
                                        e.message ?: getString(DesignR.string.error),
                                        ToastDuration.Short
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}