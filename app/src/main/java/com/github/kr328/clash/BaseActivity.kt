package com.github.kr328.clash

import android.app.ActivityManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.activity.result.contract.ActivityResultContract
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.compat.applySystemBarColorsCompat
import com.github.kr328.clash.common.compat.isAllowForceDarkCompat
import com.github.kr328.clash.common.compat.isLightNavigationBarCompat
import com.github.kr328.clash.common.compat.isLightStatusBarsCompat
import com.github.kr328.clash.common.compat.isSystemBarsTranslucentCompat
import com.github.kr328.clash.core.bridge.ClashException
import com.github.kr328.clash.design.Design
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.model.DarkMode
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.design.ui.DayNight
import com.github.kr328.clash.design.util.resolveThemedBoolean
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.design.util.showExceptionToast
import com.github.kr328.clash.remote.Broadcasts
import com.github.kr328.clash.remote.Remote
import com.github.kr328.clash.util.ActivityResultLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.*
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

abstract class BaseActivity<D : Design<*>> : AppCompatActivity(),
    CoroutineScope by MainScope(),
    Broadcasts.Observer {

    protected val uiStore by lazy { UiStore(this) }
    protected val events = Channel<Event>(Channel.UNLIMITED)
    protected var activityStarted: Boolean = false
    protected val clashRunning: Boolean
        get() = Remote.broadcasts.clashRunning
    protected var design: D? = null
        set(value) {
            field?.cancel()
            field = value
            if (value != null) {
                if (value.root.background == null) {
                    value.root.setBackgroundColor(resolveThemedColor(android.R.attr.windowBackground))
                }
                setContentView(value.root)
            } else {
                setContentView(View(this))
            }
        }

    private var defer: suspend () -> Unit = {}
    private var hasDefer = false
    private var deferRunning = false
    private var recreating = false
    private val nextRequestKey = AtomicInteger(0)
    private var dayNight: DayNight = DayNight.Day
    private var lastLaunchTarget: String? = null
    private var lastLaunchTimeMs: Long = 0L

    protected abstract suspend fun main()

    fun defer(operation: suspend () -> Unit) {
        this.defer = operation
        this.hasDefer = true
    }

    fun recreateOnce() {
        if (recreating || isFinishing || isDestroyed) return
        recreating = true
        recreate()
    }

    protected fun startActivitySafe(intent: Intent) {
        if (isFinishing || isDestroyed) return

        val now = SystemClock.uptimeMillis()
        val target = intent.component?.className ?: intent.action ?: intent.dataString
        if (target != null && target == lastLaunchTarget && now - lastLaunchTimeMs < LAUNCH_DEBOUNCE_MS) {
            return
        }
        lastLaunchTarget = target
        lastLaunchTimeMs = now

        startActivity(intent)
    }

    suspend fun <I, O> startActivityForResult(
        contracts: ActivityResultContract<I, O>,
        input: I,
    ): O = withContext(Dispatchers.Main) {
        val requestKey = nextRequestKey.getAndIncrement().toString()

        ActivityResultLifecycle().use { lifecycle, start ->
            suspendCoroutine { c ->
                activityResultRegistry.register(requestKey, lifecycle, contracts) {
                    c.resume(it)
                }.apply { start() }.launch(input)
            }
        }
    }

    suspend fun setContentDesign(design: D) {
        withContext(Dispatchers.Main.immediate) {
            if (!isDestroyed) {
                this@BaseActivity.design = design
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Apply Day/Night theme BEFORE super.onCreate so PhoneWindow and DecorView resolve
        // the exact opaque windowBackground on frame 0 without flashing or bleeding through.
        val targetDayNight = queryDayNight()
        setTheme(
            when (targetDayNight) {
                DayNight.Night -> R.style.AppThemeDark
                DayNight.Day -> R.style.AppThemeLight
            }
        )
        this.dayNight = targetDayNight

        super.onCreate(savedInstanceState)
        applyWindowAppearance()

        // Apply excludeFromRecents only when the setting or task changes to avoid redundant Binder IPCs.
        val excludeFromRecents = uiStore.hideFromRecents
        val currentTaskId = taskId
        if (lastExcludeFromRecents != excludeFromRecents || lastExcludeTaskId != currentTaskId) {
            getSystemService<ActivityManager>()?.appTasks?.forEach { task ->
                task.setExcludeFromRecents(excludeFromRecents)
            }
            lastExcludeFromRecents = excludeFromRecents
            lastExcludeTaskId = currentTaskId
        }

        // Start immediately on main so synchronous designs attach inside onCreate() on frame 0.
        launch(Dispatchers.Main.immediate) {
            main()
        }
    }

    override fun onStart() {
        super.onStart()
        activityStarted = true
        Remote.broadcasts.addObserver(this)
        events.trySend(Event.ActivityStart)
    }

    override fun onStop() {
        super.onStop()
        activityStarted = false
        Remote.broadcasts.removeObserver(this)
        events.trySend(Event.ActivityStop)
    }

    override fun onDestroy() {
        design?.cancel()
        cancel()
        super.onDestroy()
    }

    override fun finish() {
        if (!hasDefer) {
            // Finish synchronously when no async cleanup is registered so Android 14+ predictive
            // back and Activity transitions never leave an overlapping finishing window behind.
            super.finish()
            return
        }

        if (deferRunning) return
        deferRunning = true

        launch {
            try {
                defer()
            } finally {
                withContext(NonCancellable) {
                    super.finish()
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        // Android delivers onConfigurationChanged to every live Activity individually; only
        // recreate this Activity to avoid an N*N recreate storm across the back stack.
        if (queryDayNight(newConfig) != dayNight) {
            recreateOnce()
        }
    }

    open fun shouldDisplayHomeAsUpEnabled(): Boolean {
        return true
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onProfileChanged() {
        events.trySend(Event.ProfileChanged)
    }

    override fun onProfileUpdateCompleted(uuid: UUID?) {
        events.trySend(Event.ProfileUpdateCompleted)
    }

    override fun onProfileUpdateFailed(uuid: UUID?, reason: String?) {
        events.trySend(Event.ProfileUpdateFailed)
    }

    override fun onProfileLoaded() {
        events.trySend(Event.ProfileLoaded)
    }

    override fun onServiceRecreated() {
        events.trySend(Event.ServiceRecreated)
    }

    override fun onStarted() {
        events.trySend(Event.ClashStart)
    }

    override fun onStopped(cause: String?) {
        events.trySend(Event.ClashStop)

        if (cause != null && activityStarted) {
            launch {
                design?.showExceptionToast(ClashException(cause))
            }
        }
    }

    private fun queryDayNight(config: Configuration = resources.configuration): DayNight {
        return when (uiStore.darkMode) {
            DarkMode.Auto -> if (config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) DayNight.Night else DayNight.Day
            DarkMode.ForceLight -> DayNight.Day
            DarkMode.ForceDark -> DayNight.Night
        }
    }

    private fun applyWindowAppearance() {
        window.setBackgroundDrawable(ColorDrawable(resolveThemedColor(android.R.attr.windowBackground)))
        window.isAllowForceDarkCompat = false
        window.isSystemBarsTranslucentCompat = true
        window.applySystemBarColorsCompat(this)

        if (Build.VERSION.SDK_INT >= 23) {
            window.isLightStatusBarsCompat = resolveThemedBoolean(android.R.attr.windowLightStatusBar)
        }

        if (Build.VERSION.SDK_INT >= 27) {
            window.isLightNavigationBarCompat = resolveThemedBoolean(android.R.attr.windowLightNavigationBar)
        }
    }

    enum class Event {
        ServiceRecreated,
        ActivityStart,
        ActivityStop,
        ClashStop,
        ClashStart,
        ProfileLoaded,
        ProfileChanged,
        ProfileUpdateCompleted,
        ProfileUpdateFailed,
    }

    companion object {
        private const val LAUNCH_DEBOUNCE_MS = 350L
        private var lastExcludeFromRecents: Boolean? = null
        private var lastExcludeTaskId: Int = -1
    }
}
