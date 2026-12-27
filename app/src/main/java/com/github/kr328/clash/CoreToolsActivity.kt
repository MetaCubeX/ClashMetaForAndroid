package com.github.kr328.clash

import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.design.CoreToolsDesign
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

class CoreToolsActivity : BaseActivity<CoreToolsDesign>() {
    override suspend fun main() {
        val design = CoreToolsDesign(this)
        setContentDesign(design)

        var updatingGeo = false

        suspend fun refreshMemory() {
            if (!clashRunning) return
            val info = try {
                withClash { queryMemory() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return
            }
            design.patchMemory(info)
        }

        refreshMemory()

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ActivityStart -> {
                            if (!clashRunning) finish() else refreshMemory()
                        }
                        Event.ClashStart, Event.ProfileLoaded -> refreshMemory()
                        Event.ClashStop -> finish()
                        else -> Unit
                    }
                }
                design.requests.onReceive { req ->
                    when (req) {
                        CoreToolsDesign.Request.RefreshMemory -> refreshMemory()
                        CoreToolsDesign.Request.ForceGc -> {
                            if (!clashRunning) {
                                design.showToast(R.string.core_not_running, ToastDuration.Short)
                            } else {
                                val ok = try {
                                    withClash { forceGc() }
                                    true
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    false
                                }
                                if (ok) {
                                    design.showToast(R.string.force_gc_done, ToastDuration.Short)
                                    delay(150)
                                    refreshMemory()
                                }
                            }
                        }
                        CoreToolsDesign.Request.FlushDns -> {
                            if (!clashRunning) {
                                design.showToast(R.string.core_not_running, ToastDuration.Short)
                            } else {
                                val ok = try {
                                    withClash { flushDnsCache() }
                                    true
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    false
                                }
                                if (ok) {
                                    design.showToast(R.string.dns_cache_flushed, ToastDuration.Short)
                                }
                            }
                        }
                        CoreToolsDesign.Request.FlushFakeIp -> {
                            if (!clashRunning) {
                                design.showToast(R.string.core_not_running, ToastDuration.Short)
                            } else {
                                val err = try {
                                    withClash { flushFakeIpCache() }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    e.message ?: "unknown"
                                }
                                if (err.isNullOrBlank()) {
                                    design.showToast(R.string.fakeip_cache_flushed, ToastDuration.Short)
                                } else {
                                    design.showToast(
                                        getString(R.string.fakeip_flush_failed, err),
                                        ToastDuration.Long
                                    )
                                }
                            }
                        }
                        CoreToolsDesign.Request.UpdateGeo -> {
                            if (!clashRunning) {
                                design.showToast(R.string.core_not_running, ToastDuration.Short)
                            } else if (!updatingGeo) {
                                updatingGeo = true
                                design.showToast(R.string.updating_geo_databases, ToastDuration.Short)
                                launch {
                                    try {
                                        withClash { updateGeoDatabases() }
                                        design.showToast(R.string.update_geo_databases_success, ToastDuration.Short)
                                        refreshMemory()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        design.showToast(
                                            getString(R.string.update_geo_databases_failed, e.message ?: "unknown"),
                                            ToastDuration.Long
                                        )
                                    } finally {
                                        updatingGeo = false
                                    }
                                }
                            }
                        }
                        CoreToolsDesign.Request.OpenRules -> {
                            startActivity(RulesActivity::class.intent)
                        }
                        is CoreToolsDesign.Request.QueryDns -> {
                            if (!clashRunning) {
                                design.showToast(R.string.core_not_running, ToastDuration.Short)
                            } else {
                                launch {
                                    val result = try {
                                        withClash { queryDns(req.domain, req.qType) }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        com.github.kr328.clash.core.model.DnsQueryResult(
                                            status = -1,
                                            error = e.message ?: "unknown"
                                        )
                                    }
                                    design.showDnsResult(req.domain, req.qType, result)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
