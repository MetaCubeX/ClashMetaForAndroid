package com.github.kr328.clash

import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.common.util.setUUID
import com.github.kr328.clash.common.util.uuid
import com.github.kr328.clash.core.model.Rule
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.RulesDesign
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.util.withProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.util.*

/**
 * Rules of a profile, a sub-rule or a rule provider, read from the profile
 * itself, so any imported profile can be inspected, selected or not.
 */
class RulesActivity : BaseActivity<RulesDesign>() {
    override suspend fun main() {
        val uuid = intent.uuid ?: return finish()
        val scope = intent.getStringExtra(KEY_SCOPE)
            ?.let { runCatching { Rule.Scope.valueOf(it) }.getOrNull() }
            ?: Rule.Scope.Rules
        val name = intent.getStringExtra(KEY_NAME).orEmpty()

        title = when (scope) {
            Rule.Scope.Rules -> withProfile { queryByUUID(uuid) }?.name ?: return finish()
            else -> name
        }

        val testable = scope != Rule.Scope.RuleProvider
        val effectiveAvailable = testable && withContext(Dispatchers.IO) {
            val store = ServiceStore(this@RulesActivity)

            store.landingProxyJson() != null || store.bypassChinaNetwork
        }
        var effective = effectiveAvailable && intent.getBooleanExtra(KEY_EFFECTIVE, false)

        val design = RulesDesign(this, testable, effectiveAvailable, effective)

        setContentDesign(design)

        design.load(uuid, scope, name, effective)

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    // nothing to refresh
                }
                design.requests.onReceive {
                    when (it) {
                        is RulesDesign.Request.Open -> startActivity(
                            RulesActivity::class.intent
                                .setUUID(uuid)
                                .putExtra(KEY_SCOPE, it.scope.name)
                                .putExtra(KEY_NAME, it.name)
                                .putExtra(KEY_EFFECTIVE, effective)
                        )
                        is RulesDesign.Request.Effective -> {
                            effective = it.enabled

                            design.showLoading()
                            design.load(uuid, scope, name, effective)
                        }
                        is RulesDesign.Request.Match -> {
                            design.match(uuid, scope, name, effective, it.target)
                        }
                    }
                }
            }
        }
    }

    private suspend fun RulesDesign.load(uuid: UUID, scope: Rule.Scope, name: String, effective: Boolean) {
        try {
            val rules = withProfile { queryRules(uuid, scope, name, effective) }

            if (rules != null)
                patchRules(rules)
            else
                showMessage(getString(R.string.rule_set_not_downloaded))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            showMessage(e.message ?: e.toString())
        }
    }

    private suspend fun RulesDesign.match(
        uuid: UUID,
        scope: Rule.Scope,
        name: String,
        effective: Boolean,
        target: String,
    ) {
        try {
            val match = withProfile { matchRules(uuid, scope, name, effective, target) }

            if (match != null)
                showMatch(target, match)
            else
                showToast(R.string.invalid_match_target, ToastDuration.Long)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            showToast(e.message ?: e.toString(), ToastDuration.Long)
        }
    }

    companion object {
        private const val KEY_SCOPE = "scope"
        private const val KEY_NAME = "name"
        private const val KEY_EFFECTIVE = "effective"
    }
}
