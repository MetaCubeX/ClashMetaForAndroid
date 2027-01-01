package com.github.kr328.clash

import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.util.VergeBackup
import com.github.kr328.clash.common.util.WebDavClient
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.WebDavSettingsDesign
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.util.withProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

class WebDavSettingsActivity : BaseActivity<WebDavSettingsDesign>() {
    override suspend fun main() {
        val uiStore = UiStore(this)
        val design = WebDavSettingsDesign(this, uiStore)

        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive {
                }
                design.requests.onReceive {
                    when (it) {
                        WebDavSettingsDesign.Request.Sync -> sync(uiStore, design)
                    }
                }
            }
        }
    }

    private suspend fun sync(uiStore: UiStore, design: WebDavSettingsDesign) {
        val url = uiStore.webdavUrl.trim()

        if (url.isEmpty()) {
            design.showSyncFailed(getString(R.string.webdav_not_configured))
            return
        }

        design.setSyncing(true)

        try {
            val client = WebDavClient(
                url,
                uiStore.webdavUsername.trim(),
                uiStore.webdavPassword.trim()
            )

            val latest = withContext(Dispatchers.IO) { listLatestBackup(client) }
                ?: throw FileNotFoundException(getString(R.string.webdav_no_backup))

            val zip = withContext(Dispatchers.IO) { client.download(latest) }

            val remoteProfiles = withContext(Dispatchers.IO) { VergeBackup.parseRemoteProfiles(zip) }

            if (remoteProfiles.isEmpty()) {
                throw FileNotFoundException(getString(R.string.webdav_no_subscription))
            }

            val existing = withProfile { queryAll() }

            var updated = 0
            var created = 0
            var failed = 0

            for (remote in remoteProfiles) {
                val match = existing.firstOrNull { it.name == remote.name }

                try {
                    if (match != null) {
                        withProfile {
                            patch(match.uuid, remote.name, remote.url, match.interval, match.ageSecretKey)
                        }

                        try {
                            withProfile { commit(match.uuid) }
                            updated++
                        } catch (e: Exception) {
                            runCatching { withProfile { release(match.uuid) } }
                            throw e
                        }
                    } else {
                        val uuid = withProfile {
                            create(Profile.Type.Url, remote.name, remote.url, null)
                        }

                        try {
                            withProfile { commit(uuid) }
                            created++
                        } catch (e: Exception) {
                            runCatching { withProfile { delete(uuid) } }
                            throw e
                        }
                    }
                } catch (e: Exception) {
                    failed++

                    Log.w("Sync profile ${remote.name} failed", e)
                }
            }

            uiStore.webdavLastSync = (System.currentTimeMillis() / 1000).toInt()

            design.showSyncResult(updated, created, failed)
        } catch (e: Exception) {
            Log.w("WebDAV sync failed", e)

            design.showSyncFailed(e.message ?: e.javaClass.simpleName)
        } finally {
            design.setSyncing(false)
        }
    }

    // Verge stores backups in a "clash-verge-rev-backup" subdirectory under the
    // configured WebDAV URL; fall back to it when the URL itself has no backups
    private fun listLatestBackup(client: WebDavClient): String? {
        val root = runCatching { client.listBackupFiles() }

        val files = root.getOrDefault(emptyList()).ifEmpty {
            runCatching { client.listBackupFiles(VergeBackup.BACKUP_DIR) }
                .getOrElse { root.getOrThrow() }
        }

        return files.lastOrNull()
    }
}
