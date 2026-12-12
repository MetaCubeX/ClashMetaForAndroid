package com.github.kr328.clash.util

import android.os.DeadObjectException
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.remote.Remote
import com.github.kr328.clash.service.remote.IClashManager
import com.github.kr328.clash.service.remote.IProfileManager
import com.github.kr328.clash.service.remote.IRemoteService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

suspend fun <T> withClash(block: suspend IClashManager.() -> T): T =
    withManager(IRemoteService::clash, block)

suspend fun <T> withProfile(block: suspend IProfileManager.() -> T): T =
    withManager(IRemoteService::profile, block)

private suspend fun <M, T> withManager(
    manager: (IRemoteService) -> M,
    block: suspend M.() -> T
): T {
    while (true) {
        val remote = Remote.service.awaitRemote()
        val client = manager(remote)

        try {
            return withContext(Dispatchers.IO) { client.block() }
        } catch (e: DeadObjectException) {
            Log.w("Remote services panic")

            Remote.service.resetIfCurrent(remote)
        }
    }
}
