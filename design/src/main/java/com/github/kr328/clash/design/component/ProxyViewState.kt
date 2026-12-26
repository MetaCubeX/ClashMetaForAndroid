package com.github.kr328.clash.design.component

import android.graphics.Color
import android.os.SystemClock
import com.github.kr328.clash.core.model.Proxy
import com.github.kr328.clash.design.model.ProxyState
import kotlin.math.absoluteValue
import kotlin.math.max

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

    private var delay: Int = Int.MIN_VALUE
    private var parentNow: String = ""
    private var linkNow: String? = null

    private var lastFrameTime = SystemClock.uptimeMillis()

    fun update(snap: Boolean): Boolean {
        val frameTime = SystemClock.uptimeMillis()
        var invalidate = false

        if (proxy.isGroup) {
            title = proxy.name

            if (link == null) {
                subtitle = proxy.type
            } else {
                if (linkNow !== link.now) {
                    linkNow = link.now

                    subtitle = if (link.now.isEmpty()) {
                        proxy.type
                    } else {
                        "%s · %s".format(proxy.type, compactTargetName(proxy.name, link.now))
                    }
                }
            }
        } else {
            title = proxy.title
            subtitle = proxy.subtitle
        }

        if (delay != proxy.delay) {
            delay = proxy.delay
            if (proxy.delay in 0..Short.MAX_VALUE) {
                delayValue = proxy.delay
                delayText = "${proxy.delay}ms"
            } else {
                delayValue = -1
                delayText = ""
            }
        }

        if (parentNow !== parent.now) {
            parentNow = parent.now
            selected = proxy.name == parent.now
        }

        if (selected) {
            controls = config.selectedControl
            subtitleControl = config.selectedSubtitleControl
            delayControl = config.selectedDelayControl
        } else {
            controls = config.unselectedControl
            subtitleControl = config.unselectedSubtitleControl
            delayControl = when {
                delayValue < 0 -> config.unselectedSubtitleControl
                delayValue < 150 -> config.delayFastColor
                delayValue <= 400 -> config.delayMediumColor
                else -> config.delaySlowColor
            }
        }

        if (snap) {
            background = if (selected) config.selectedBackground else config.unselectedBackground
        } else {
            val target = if (selected) config.selectedBackground else config.unselectedBackground

            if (background != target) {
                val sa = Color.alpha(background)
                val sr = Color.red(background)
                val sg = Color.green(background)
                val sb = Color.blue(background)

                val ta = Color.alpha(target)
                val tr = Color.red(target)
                val tg = Color.green(target)
                val tb = Color.blue(target)

                val da = ta - sa
                val dr = tr - sr
                val dg = tg - sg
                val db = tb - sb

                val max = max(
                    da.absoluteValue,
                    max(
                        dr.absoluteValue,
                        max(
                            dg.absoluteValue,
                            db.absoluteValue
                        )
                    )
                )

                val frameOffset = frameTime - lastFrameTime

                val colorOffset = (frameOffset / max.toFloat().coerceAtLeast(0.001f))
                    .coerceIn(0.0f, 1.0f)

                background = if (colorOffset > 0.999f) {
                    target
                } else {
                    Color.argb(
                        (sa + da * colorOffset).toInt(),
                        (sr + dr * colorOffset).toInt(),
                        (sg + dg * colorOffset).toInt(),
                        (sb + db * colorOffset).toInt()
                    )
                }

                invalidate = true
            }
        }

        lastFrameTime = frameTime

        return invalidate
    }

    companion object {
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
