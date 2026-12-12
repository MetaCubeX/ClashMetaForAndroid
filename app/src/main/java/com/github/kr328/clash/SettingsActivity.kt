package com.github.kr328.clash

import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.design.SettingsDesign

class SettingsActivity : BaseActivity<SettingsDesign>() {
    override suspend fun main() {
        val design = SettingsDesign(this)

        setContentDesign(design)

        handleRequests(design) {
            when (it) {
                SettingsDesign.Request.StartApp ->
                    startActivity(AppSettingsActivity::class.intent)
                SettingsDesign.Request.StartNetwork ->
                    startActivity(NetworkSettingsActivity::class.intent)
                SettingsDesign.Request.StartLandingProxy ->
                    startActivity(LandingProxySettingsActivity::class.intent)
                SettingsDesign.Request.StartOverride ->
                    startActivity(OverrideSettingsActivity::class.intent)
                SettingsDesign.Request.StartMetaFeature ->
                    startActivity(MetaFeatureSettingsActivity::class.intent)
            }
        }
    }
}