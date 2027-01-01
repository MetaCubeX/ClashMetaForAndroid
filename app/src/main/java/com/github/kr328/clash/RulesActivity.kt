package com.github.kr328.clash

import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.RulesDesign
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.util.showExceptionToast
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select

class RulesActivity : BaseActivity<RulesDesign>() {
    override suspend fun main() {
        val design = RulesDesign(this)
        setContentDesign(design)

        suspend fun reloadRules(): Boolean {
            if (!clashRunning) return false
            val list = try {
                withClash { queryRules() }.rules
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Query rules failed", e)
                design.showExceptionToast(e)
                return false
            }
            design.patchRules(list)
            return true
        }

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ActivityStart -> if (!clashRunning) finish() else reloadRules()
                        Event.ClashStart, Event.ProfileLoaded -> reloadRules()
                        Event.ClashStop -> finish()
                        else -> Unit
                    }
                }
                design.requests.onReceive { req ->
                    when (req) {
                        RulesDesign.Request.Refresh -> reloadRules()
                        is RulesDesign.Request.SetDisabled -> {
                            if (!clashRunning) {
                                design.rebindRule(req.index)
                                return@onReceive
                            }
                            val ok = try {
                                withClash { setRuleDisabled(req.index, req.disabled) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w("Update rule ${req.index} failed", e)
                                design.showExceptionToast(e)
                                design.rebindRule(req.index)
                                return@onReceive
                            }
                            if (ok) {
                                design.showToast(
                                    if (req.disabled) R.string.rule_disabled else R.string.rule_enabled,
                                    ToastDuration.Short
                                )
                                if (reloadRules()) design.rebindRule(req.index)
                            } else {
                                design.showToast(R.string.unavailable, ToastDuration.Short)
                                design.rebindRule(req.index)
                            }
                        }
                    }
                }
            }
        }
    }
}
