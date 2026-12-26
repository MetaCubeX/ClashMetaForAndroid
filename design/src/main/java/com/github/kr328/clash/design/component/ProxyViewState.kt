package com.github.kr328.clash.design.component

import android.graphics.Color
import android.os.SystemClock
import com.github.kr328.clash.core.model.Proxy
import com.github.kr328.clash.design.model.ProxyState

class ProxyViewState(
    val config: ProxyViewConfig,
    val proxy: Proxy,
    private val parent: ProxyState,
    private val link: ProxyState?
) {
    var title: String = ""
    var subtitle: String = ""
    var delayText: String = ""
    var delayValue: Int = -1
    var selected: Boolean = false
    var background: Int = config.unselectedBackground
    var controls: Int = config.unselectedControl
    var subtitleControl: Int = config.unselectedSubtitleControl
    var delayControl: Int = config.unselectedSubtitleControl

    // Per-proxy cached text shaping results so recycled ProxyViews skip HarfBuzz JNI calls on fling.
    internal var layoutWidth: Int = -1
    internal var layoutProxyLine: Int = -1
    internal var layoutTitleSize: Float = -1f
    internal var layoutSubtitleSize: Float = -1f
    internal var layoutTitle: String? = null
    internal var layoutSubtitle: String? = null
    internal var layoutDelayText: String? = null
    internal var titleLine1: String = ""
    internal var titleLine2: String = ""
    internal var subLine1: String = ""
    internal var subLine2: String = ""
    internal var cachedDelayWidth: Float = 0f

    private var initialized: Boolean = false
    private var delay: Int = Int.MIN_VALUE
    private var parentNow: String? = null
    private var linkNow: String? = null

    private var animating: Boolean = false
    private var animStartTime: Long = 0L
    private var animStartColor: Int = background
    private var animTargetColor: Int = background

    fun update(snap: Boolean): Boolean {
        val currentParentNow = parent.now
        val currentLinkNow = link?.now
        val currentDelay = proxy.delay

        // Ultra-fast idle path during 120Hz scrolling: 0 syscalls, 0 allocations when nothing changed.
        if (initialized && !snap && !animating &&
            parentNow === currentParentNow &&
            delay == currentDelay &&
            linkNow === currentLinkNow
        ) {
            return false
        }

        if (!initialized) {
            initialized = true
            if (proxy.isGroup) {
                title = proxy.name
                if (link == null) {
                    subtitle = proxy.type
                }
            } else {
                title = proxy.title
                subtitle = proxy.subtitle
            }
        }

        if (proxy.isGroup && link != null && linkNow !== currentLinkNow) {
            linkNow = currentLinkNow
            subtitle = if (currentLinkNow.isNullOrEmpty()) {
                proxy.type
            } else {
                "${proxy.type} · ${compactTargetName(proxy.name, currentLinkNow)}"
            }
        }

        if (delay != currentDelay) {
            delay = currentDelay
            if (currentDelay in 0..Short.MAX_VALUE) {
                delayValue = currentDelay
                delayText = "${currentDelay}ms"
            } else {
                delayValue = -1
                delayText = ""
            }
            updateDelayControl()
        }

        if (parentNow !== currentParentNow) {
            parentNow = currentParentNow
            val newSelected = proxy.name == currentParentNow
            if (selected != newSelected || !animating) {
                selected = newSelected
                updateControls()
            }
        } else if (snap) {
            updateControls()
        }

        val target = if (selected) config.selectedBackground else config.unselectedBackground

        if (snap) {
            background = target
            animTargetColor = target
            animStartColor = target
            animating = false
            return false
        }

        if (background == target) {
            animating = false
            return false
        }

        val now = SystemClock.uptimeMillis()
        if (!animating || animTargetColor != target) {
            animating = true
            animStartTime = now
            animStartColor = background
            animTargetColor = target
        }

        val elapsed = now - animStartTime
        if (elapsed >= ANIM_DURATION_MS) {
            background = target
            animating = false
            return false
        }

        val t = (elapsed.toFloat() / ANIM_DURATION_MS).coerceIn(0f, 1f)
        // EaseOutCubic for crisp, responsive 120Hz selection feedback.
        val inv = 1f - t
        val eased = 1f - inv * inv * inv

        val sa = Color.alpha(animStartColor)
        val sr = Color.red(animStartColor)
        val sg = Color.green(animStartColor)
        val sb = Color.blue(animStartColor)

        val ta = Color.alpha(target)
        val tr = Color.red(target)
        val tg = Color.green(target)
        val tb = Color.blue(target)

        background = Color.argb(
            (sa + (ta - sa) * eased + 0.5f).toInt(),
            (sr + (tr - sr) * eased + 0.5f).toInt(),
            (sg + (tg - sg) * eased + 0.5f).toInt(),
            (sb + (tb - sb) * eased + 0.5f).toInt()
        )

        return true
    }

    private fun updateControls() {
        if (selected) {
            controls = config.selectedControl
            subtitleControl = config.selectedSubtitleControl
            delayControl = config.selectedDelayControl
        } else {
            controls = config.unselectedControl
            subtitleControl = config.unselectedSubtitleControl
            updateDelayControl()
        }
    }

    private fun updateDelayControl() {
        if (selected) {
            delayControl = config.selectedDelayControl
        } else {
            delayControl = when {
                delayValue < 0 -> config.unselectedSubtitleControl
                delayValue < 150 -> config.delayFastColor
                delayValue <= 400 -> config.delayMediumColor
                else -> config.delaySlowColor
            }
        }
    }

    companion object {
        private const val ANIM_DURATION_MS = 160L
        private val TOKEN_SEPARATORS = charArrayOf('-', ' ', '|', '/', '_')
        private val TRIM_SEPARATORS = charArrayOf('-', ' ', '|', '/', '_', '·', '(', ')')

        /**
         * Strips leading cloud/region tokens from [targetName] when they already appear
         * verbatim in [groupName] (e.g. "TW 台湾(AWS)" + "AWS 台湾-Hy2" -> "Hy2",
         * "GCP 自动选择" + "GCP 香港-Hy2" -> "香港-Hy2"), always keeping at least the
         * final distinguishing token.
         */
        private fun compactTargetName(groupName: String, targetName: String): String {
            if (groupName.isEmpty() || targetName.isEmpty()) return targetName

            val tokens = targetName.split(*TOKEN_SEPARATORS)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (tokens.size <= 1) return targetName

            var drop = 0
            while (drop < tokens.size - 1) {
                val token = tokens[drop]
                if (token.length >= 2 && groupName.contains(token, ignoreCase = true)) {
                    drop++
                } else {
                    break
                }
            }
            if (drop == 0) return targetName

            var cursor = 0
            for (i in 0 until drop) {
                val pos = targetName.indexOf(tokens[i], cursor)
                if (pos < 0) return targetName
                cursor = pos + tokens[i].length
            }

            val compacted = targetName.substring(cursor).trimStart(*TRIM_SEPARATORS)
            return compacted.ifEmpty { targetName }
        }
    }
}
