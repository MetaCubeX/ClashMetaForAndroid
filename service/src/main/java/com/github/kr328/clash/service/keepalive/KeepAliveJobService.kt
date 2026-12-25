package com.github.kr328.clash.service.keepalive

import android.app.job.JobParameters
import android.app.job.JobService
import com.github.kr328.clash.common.log.Log

class KeepAliveJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        val jobId = params?.jobId
        val source = if (jobId == KeepAliveScheduler.RECOVERY_JOB_ID) "recovery_job" else "watchdog_job"

        Log.d("KeepAlive: $source executed")

        KeepAliveScheduler.onCheckAlive(
            this,
            source,
            allowImmediate = true,
            ignoreDelay = jobId == KeepAliveScheduler.RECOVERY_JOB_ID
        )

        jobFinished(params, false)

        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
