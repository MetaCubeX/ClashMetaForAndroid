package com.github.kr328.clash

import com.github.kr328.clash.common.util.ticker
import com.github.kr328.clash.core.model.ConnectionsSnapshot
import com.github.kr328.clash.design.ConnectionsDesign
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import java.util.concurrent.TimeUnit

class ConnectionsActivity : BaseActivity<ConnectionsDesign>() {
    override suspend fun main() {
        val design = ConnectionsDesign(this)
        setContentDesign(design)
        suspend fun refresh() = design.patchSnapshot(
            if (clashRunning) runCatching { withClash { queryConnections() } }.getOrDefault(ConnectionsSnapshot())
            else ConnectionsSnapshot()
        )
        refresh()
        val ticker = ticker(TimeUnit.SECONDS.toMillis(1))
        while (isActive) {
            select<Unit> {
                events.onReceive {
                    if (it in setOf(Event.ActivityStart, Event.ClashStart, Event.ProfileLoaded, Event.ClashStop)) refresh()
                }
                design.requests.onReceive { req ->
                    if (clashRunning) runCatching {
                        withClash { closeConnection(if (req is ConnectionsDesign.Request.Close) req.id else "") }
                    }
                    refresh()
                }
                if (activityStarted && clashRunning) ticker.onReceive { refresh() }
            }
        }
    }
}
