package com.github.kr328.clash.service.clash.module

import android.app.Service
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.bridge.Bridge
import com.github.kr328.clash.service.StatusProvider
import com.github.kr328.clash.service.data.ImportedDao
import com.github.kr328.clash.service.data.SelectionDao
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.EXTRA_SAME_BUNDLE
import com.github.kr328.clash.service.util.ProfileRevision
import com.github.kr328.clash.service.util.importedDir
import com.github.kr328.clash.service.util.sendProfileLoaded
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.select
import java.util.*

class ConfigurationModule(service: Service) : Module<ConfigurationModule.LoadException>(service) {
    data class LoadException(val message: String)

    private val store = ServiceStore(service)
    private val reload = Channel<Unit>(Channel.CONFLATED)

    override suspend fun run() {
        val broadcasts = receiveBroadcast {
            addAction(Intents.ACTION_PROFILE_CHANGED)
            addAction(Intents.ACTION_OVERRIDE_CHANGED)
        }

        var loaded: UUID? = null
        var revision: ByteArray? = null

        reload.trySend(Unit)

        while (true) {
            var sameBundle = false
            val changed: UUID? = select {
                broadcasts.onReceive {
                    if (it.action == Intents.ACTION_PROFILE_CHANGED) {
                        sameBundle = it.getBooleanExtra(EXTRA_SAME_BUNDLE, false)
                        UUID.fromString(it.getStringExtra(Intents.EXTRA_UUID))
                    } else null
                }
                reload.onReceive {
                    null
                }
            }

            try {
                val current = store.activeProfile
                    ?: throw NullPointerException("No profile selected")

                if (current == loaded && changed != null && changed != loaded)
                    continue

                val active = ImportedDao().queryByUUID(current)
                    ?: throw NullPointerException("No profile selected")

                Clash.setAgeSecretKey(active.ageSecretKey?.takeIf { it.isNotBlank() })

                val dir = service.importedDir.resolve(active.uuid.toString())
                fun fingerprint(): ByteArray? {
                    if (!ProfileRevision.valid(active.expire, System.currentTimeMillis())) return null
                    return try {
                        ProfileRevision.read(
                            dir, active.uuid.toString(), active.source, active.name, active.type.toString(),
                            active.interval.toString(), active.createdAt.toString(), active.ageSecretKey,
                            active.upload.toString(), active.download.toString(), active.total.toString(),
                            active.expire.toString(),
                            Bridge.nativeReadOverride(Clash.OverrideSlot.Persist.ordinal),
                            Bridge.nativeReadOverride(Clash.OverrideSlot.Session.ordinal)
                        )
                    } catch (_: Exception) {
                        null
                    }
                }

                val before = fingerprint()
                val reuse = ProfileRevision.reuse(
                    sameBundle && changed == current && current == loaded, revision, before,
                    active.expire, System.currentTimeMillis()
                ) { Clash.queryGroupNames(false) }
                if (reuse) continue

                Clash.load(dir).await()

                val remove = SelectionDao().querySelections(active.uuid)
                    .filterNot { Clash.patchSelector(it.proxy, it.selected) }
                    .map { it.proxy }

                SelectionDao().removeSelections(active.uuid, remove)

                loaded = current
                revision = before?.takeIf { it.contentEquals(fingerprint()) }
                StatusProvider.currentProfile = active.name

                service.sendProfileLoaded(current)

                Log.d("Profile ${active.name} loaded")
            } catch (e: Exception) {
                return enqueueEvent(LoadException(e.message ?: "Unknown"))
            }
        }
    }
}
