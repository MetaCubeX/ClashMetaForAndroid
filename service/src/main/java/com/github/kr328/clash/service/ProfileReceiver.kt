package com.github.kr328.clash.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.Global
import com.github.kr328.clash.common.compat.pendingIntentFlags
import com.github.kr328.clash.common.compat.startForegroundServiceCompat
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.util.componentName
import com.github.kr328.clash.common.util.setUUID
import com.github.kr328.clash.common.util.uuid
import com.github.kr328.clash.service.data.Imported
import com.github.kr328.clash.service.data.ImportedDao
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.service.util.importedDir
import com.github.kr328.clash.service.util.sendProfileUpdateCompleted
import com.github.kr328.clash.service.util.sendProfileUpdateFailed
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.TimeUnit

class ProfileReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> {
                val pendingResult = goAsync()
                val app = context.applicationContext
                Global.launch {
                    try {
                        reset()
                        rescheduleAll(app)
                    } catch (e: Exception) {
                        Log.w("Reschedule profile updates failed: ${e.message}", e)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            Intents.ACTION_PROFILE_REQUEST_UPDATE -> {
                val redirect = Intent(intent).setComponent(ProfileWorker::class.componentName)

                try {
                    context.startForegroundServiceCompat(redirect)
                } catch (e: Exception) {
                    Log.w("Unable to start ProfileWorker in foreground: ${e.message}", e)
                    val uuid = intent.uuid ?: return
                    val app = context.applicationContext
                    val pendingResult = goAsync()
                    Global.launch {
                        try {
                            val imported = ImportedDao().queryByUUID(uuid) ?: return@launch
                            try {
                                ProfileProcessor.update(app, imported.uuid, null)
                                app.sendProfileUpdateCompleted(imported.uuid)
                                scheduleNext(app, imported)
                            } catch (updateError: Exception) {
                                Log.w("Fallback profile update failed: ${updateError.message}", updateError)
                                app.sendProfileUpdateFailed(imported.uuid, updateError.message ?: "Unknown")
                                scheduleRetry(app, imported)
                            }
                        } catch (inner: Exception) {
                            Log.w("Profile update recovery failed: ${inner.message}", inner)
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }
        }
    }

    companion object {
        private val RETRY_DELAY = TimeUnit.MINUTES.toMillis(15)
        private val failures = HashMap<UUID, Int>()

        private val lock = Mutex()
        private var initialized: Boolean = false

        suspend fun rescheduleAll(context: Context) = lock.withLock {
            if (initialized)
                return

            initialized = true

            Log.i("Reschedule all profiles update")

            ImportedDao().queryAllUUIDs()
                .mapNotNull { ImportedDao().queryByUUID(it) }
                .filter { it.type != Profile.Type.File }
                .forEach { scheduleNext(context, it) }
        }

        fun cancelNext(context: Context, imported: Imported) {
            synchronized(failures) {
                failures.remove(imported.uuid)
            }

            val intent = pendingIntentOf(context, imported)

            context.getSystemService<AlarmManager>()?.cancel(intent)
        }

        fun schedule(context: Context, imported: Imported) {
            val intent = pendingIntentOf(context, imported)

            context.getSystemService<AlarmManager>()?.cancel(intent)

            intent.send(context, 0, null)
        }

        fun scheduleNext(context: Context, imported: Imported) {
            synchronized(failures) {
                failures.remove(imported.uuid)
            }

            val intent = pendingIntentOf(context, imported)

            context.getSystemService<AlarmManager>()?.cancel(intent)

            if (imported.interval < TimeUnit.MINUTES.toMillis(15))
                return

            val current = System.currentTimeMillis()
            val last = context.importedDir
                .resolve(imported.uuid.toString())
                .resolve("config.yaml")
                .lastModified()

            // file not existed
            if (last <= 0L)
                return

            val interval = (imported.interval - (current - last)).coerceAtLeast(0)

            context.getSystemService<AlarmManager>()
                ?.set(AlarmManager.RTC, current + interval, intent)
        }

        fun scheduleRetry(context: Context, imported: Imported) {
            val intent = pendingIntentOf(context, imported)

            context.getSystemService<AlarmManager>()?.cancel(intent)

            if (imported.interval < TimeUnit.MINUTES.toMillis(15))
                return

            // retry after a failed update: 15, 30, 60 ... minutes, never later than the profile's own interval
            val attempt = synchronized(failures) {
                val next = (failures[imported.uuid] ?: 0) + 1
                failures[imported.uuid] = next
                next
            }
            val delay = minOf(imported.interval, RETRY_DELAY shl (attempt - 1).coerceAtMost(10))

            context.getSystemService<AlarmManager>()
                ?.set(AlarmManager.RTC, System.currentTimeMillis() + delay, intent)
        }

        private suspend fun reset() = lock.withLock {
            initialized = false
        }

        private fun pendingIntentOf(context: Context, imported: Imported): PendingIntent {
            val intent = Intent(Intents.ACTION_PROFILE_REQUEST_UPDATE)
                .setComponent(ProfileReceiver::class.componentName)
                .setUUID(imported.uuid)

            return PendingIntent.getBroadcast(
                context,
                0,
                intent,
                pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
            )
        }
    }
}