package com.github.kr328.clash

import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.ConfigurationOverride
import com.github.kr328.clash.design.OverrideSettingsDesign
import com.github.kr328.clash.util.withClash

class OverrideSettingsActivity : BaseActivity<OverrideSettingsDesign>() {
    override suspend fun main() {
        val design = OverrideSettingsDesign(this, editOverride())

        setContentDesign(design)

        handleRequests(design) {
            if (design.requestResetConfirm()) resetOverride()
        }
    }
}

internal suspend fun BaseActivity<*>.editOverride(): ConfigurationOverride {
    val configuration = withClash { queryOverride(Clash.OverrideSlot.Persist) }
    defer { withClash { patchOverride(Clash.OverrideSlot.Persist, configuration) } }
    return configuration
}

internal fun BaseActivity<*>.resetOverride() {
    defer { withClash { clearOverride(Clash.OverrideSlot.Persist) } }
    finish()
}
