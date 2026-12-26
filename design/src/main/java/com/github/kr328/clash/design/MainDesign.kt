package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.github.kr328.clash.core.model.TunnelState
import com.github.kr328.clash.core.util.trafficTotal
import com.github.kr328.clash.design.databinding.DesignAboutBinding
import com.github.kr328.clash.design.databinding.DesignMainBinding
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.design.util.root
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainDesign(context: Context) : Design<MainDesign.Request>(context) {
    enum class Request {
        ToggleStatus,
        OpenProxy,
        OpenProfiles,
        OpenProviders,
        OpenLogs,
        OpenSettings,
        OpenHelp,
        OpenAbout,
    }

    private val binding = DesignMainBinding
        .inflate(context.layoutInflater, context.root, false)

    private var aboutDialog: AlertDialog? = null
    private var lastForwarded: Long = Long.MIN_VALUE
    private var lastMode: TunnelState.Mode? = null
    private var lastClashRunning: Boolean? = null
    private var lastHasProviders: Boolean? = null
    private var profileNameInitialized: Boolean = false
    private var lastProfileName: String? = null

    override val root: View
        get() = binding.root

    suspend fun setProfileName(name: String?) {
        if (profileNameInitialized && lastProfileName == name) return
        withContext(Dispatchers.Main.immediate) {
            if (profileNameInitialized && lastProfileName == name) return@withContext
            profileNameInitialized = true
            lastProfileName = name
            binding.profileName = name
        }
    }

    suspend fun setClashRunning(running: Boolean) {
        if (lastClashRunning == running) return
        withContext(Dispatchers.Main.immediate) {
            if (lastClashRunning == running) return@withContext
            lastClashRunning = running
            binding.clashRunning = running
        }
    }

    suspend fun setForwarded(value: Long) {
        if (lastForwarded == value) return
        val formatted = value.trafficTotal()
        withContext(Dispatchers.Main.immediate) {
            if (lastForwarded == value) return@withContext
            lastForwarded = value
            if (binding.forwarded != formatted) {
                binding.forwarded = formatted
            }
        }
    }

    suspend fun setMode(mode: TunnelState.Mode) {
        if (lastMode == mode) return
        withContext(Dispatchers.Main.immediate) {
            if (lastMode == mode) return@withContext
            lastMode = mode
            binding.mode = when (mode) {
                TunnelState.Mode.Direct -> context.getString(R.string.direct_mode)
                TunnelState.Mode.Global -> context.getString(R.string.global_mode)
                TunnelState.Mode.Rule -> context.getString(R.string.rule_mode)
                else -> context.getString(R.string.rule_mode)
            }
        }
    }

    suspend fun setHasProviders(has: Boolean) {
        if (lastHasProviders == has) return
        withContext(Dispatchers.Main.immediate) {
            if (lastHasProviders == has) return@withContext
            lastHasProviders = has
            binding.hasProviders = has
        }
    }

    suspend fun showAbout(versionName: String) {
        withContext(Dispatchers.Main) {
            if (aboutDialog?.isShowing == true) return@withContext

            val binding = DesignAboutBinding.inflate(context.layoutInflater).apply {
                this.versionName = versionName
            }

            val dialog = AlertDialog.Builder(context)
                .setView(binding.root)
                .show()
            dialog.setOnDismissListener {
                if (aboutDialog === dialog) {
                    aboutDialog = null
                }
            }
            aboutDialog = dialog
        }
    }

    init {
        binding.self = this

        binding.colorClashStarted = context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)
        binding.colorClashStopped = context.resolveThemedColor(R.attr.colorClashStopped)
    }

    fun request(request: Request) {
        requests.trySend(request)
    }
}