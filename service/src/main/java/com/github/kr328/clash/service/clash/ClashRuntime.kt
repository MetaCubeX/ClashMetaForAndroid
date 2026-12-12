package com.github.kr328.clash.service.clash

import android.app.Service
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.service.clash.module.*
import com.github.kr328.clash.service.data.Imported
import com.github.kr328.clash.service.data.SelectionDao
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

internal val globalLock = Mutex()

internal class ClashRuntime(private val scope: CoroutineScope) {
    fun <T : Module<*>> install(module: T): T {
        scope.launch { module.execute() }
        return module
    }

    fun installBackgroundModules(service: Service) {
        if (ServiceStore(service).dynamicNotification)
            install(DynamicNotificationModule(service))
        else
            install(StaticNotificationModule(service))

        install(AppListCacheModule(service))
        install(TimeZoneModule(service))
    }
}

internal fun CoroutineScope.launchClashRuntime(block: suspend ClashRuntime.() -> Unit) =
    launch(Dispatchers.IO) {
        globalLock.withLock {
            Log.d("ClashRuntime: initialize")
            ClashPreview.invalidate()

            try {
                resetSession()
                ClashRuntime(this).block()
                cancel()
            } finally {
                withContext(NonCancellable) {
                    resetSession()
                    Log.d("ClashRuntime: destroyed")
                }
            }
        }
    }

private fun resetSession() {
    Clash.reset()
    Clash.clearOverride(Clash.OverrideSlot.Session)
}

internal suspend fun Imported.loadIntoClash(
    dir: File, landing: String?, bypassChina: Boolean, preview: Boolean
) {
    Clash.setAgeSecretKey(ageSecretKey?.takeIf { it.isNotBlank() })
    Clash.setLandingProxy(landing)
    Clash.setBypassChina(bypassChina)
    Clash.load(dir, preview).await()

    val selections = SelectionDao()
    val stale = selections.querySelections(uuid)
        .filterNot { Clash.patchSelector(it.proxy, it.selected) }
        .map { it.proxy }
    selections.removeSelections(uuid, stale)
}
