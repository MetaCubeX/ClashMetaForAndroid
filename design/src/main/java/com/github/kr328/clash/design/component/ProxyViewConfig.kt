package com.github.kr328.clash.design.component

import android.content.Context
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.getPixels
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.design.util.resolveThemedResourceId

class ProxyViewConfig(val context: Context, var proxyLine: Int) {
    private val density = context.resources.displayMetrics.density
    private val colorSurface = context.resolveThemedColor(com.google.android.material.R.attr.colorSurface)
    private val isDarkSurface = ColorUtils.calculateLuminance(colorSurface) < 0.5

    val clickableBackground =
        context.resolveThemedResourceId(android.R.attr.selectableItemBackground)

    val selectedControl = context.resolveThemedColor(com.google.android.material.R.attr.colorOnPrimary)
    val selectedSubtitleControl = ColorUtils.setAlphaComponent(selectedControl, 212)
    val selectedDelayControl = ColorUtils.setAlphaComponent(selectedControl, 235)
    val selectedBackground = context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)

    val unselectedControl = context.resolveThemedColor(com.google.android.material.R.attr.colorOnSurface)
    val unselectedSubtitleControl = ColorUtils.setAlphaComponent(unselectedControl, 166)
    val unselectedBorderColor = ColorUtils.setAlphaComponent(
        unselectedControl,
        if (isDarkSurface) 28 else 18
    )
    val unselectedBackground: Int
        get() = if (proxyLine == 1) Color.TRANSPARENT else colorSurface

    // WCAG-friendly latency badge colors adapted for light and dark surfaces.
    val delayFastColor = if (isDarkSurface) 0xFF81C784.toInt() else 0xFF2E7D32.toInt()
    val delayMediumColor = if (isDarkSurface) 0xFFFFB74D.toInt() else 0xFFE65100.toInt()
    val delaySlowColor = if (isDarkSurface) 0xFFEF5350.toInt() else 0xFFC62828.toInt()

    // Pre-resolve dimension pixels once to avoid synchronized Resources lookups on every measure/draw.
    private val layoutPaddingGrid2 = context.getPixels(R.dimen.proxy_layout_padding).toFloat()
    private val layoutPaddingGrid3 = context.getPixels(R.dimen.proxy_layout_padding_grid3).toFloat()
    private val contentPaddingGrid1 = density * 14f
    private val contentPaddingGrid2 = context.getPixels(R.dimen.proxy_content_padding).toFloat()
    private val contentPaddingGrid3 = context.getPixels(R.dimen.proxy_content_padding_grid3).toFloat()
    private val textMarginGrid2 = context.getPixels(R.dimen.proxy_text_margin).toFloat()
    private val textMarginGrid3 = context.getPixels(R.dimen.proxy_text_margin_grid3).toFloat()
    private val textSizeGrid1 = context.getPixels(R.dimen.proxy_text_size).toFloat() * 1.08f
    private val textSizeGrid2 = context.getPixels(R.dimen.proxy_text_size).toFloat()
    private val textSizeGrid3 = context.getPixels(R.dimen.proxy_text_size_grid3).toFloat()
    private val subtitleTextSizeGrid1 = context.getPixels(R.dimen.proxy_subtitle_text_size).toFloat() * 1.08f
    private val subtitleTextSizeGrid2 = context.getPixels(R.dimen.proxy_subtitle_text_size).toFloat()
    private val subtitleTextSizeGrid3 = context.getPixels(R.dimen.proxy_subtitle_text_size_grid3).toFloat()

    val layoutPadding: Float
        get() = when (proxyLine) {
            1 -> 0f
            3 -> layoutPaddingGrid3
            else -> layoutPaddingGrid2
        }

    val contentPadding: Float
        get() = when (proxyLine) {
            1 -> contentPaddingGrid1
            3 -> contentPaddingGrid3
            else -> contentPaddingGrid2
        }

    val textMargin: Float
        get() = if (proxyLine == 3) textMarginGrid3 else textMarginGrid2

    val textSize: Float
        get() = when (proxyLine) {
            1 -> textSizeGrid1
            3 -> textSizeGrid3
            else -> textSizeGrid2
        }

    val subtitleTextSize: Float
        get() = when (proxyLine) {
            1 -> subtitleTextSizeGrid1
            3 -> subtitleTextSizeGrid3
            else -> subtitleTextSizeGrid2
        }

    val shadow = Color.argb(
        0x18,
        Color.red(Color.DKGRAY),
        Color.green(Color.DKGRAY),
        Color.blue(Color.DKGRAY),
    )

    val cardRadius = context.getPixels(R.dimen.proxy_card_radius).toFloat()
    var cardOffset = context.getPixels(R.dimen.proxy_card_offset).toFloat()
    val cardElevation = density * 1.5f
    val borderStrokeWidth = (density * 0.75f).coerceAtLeast(1f)
    val verticalPaddingCompact = density * 6.5f
    val verticalPaddingBalanced = density * 9f
    val verticalPaddingRelaxed = density * 11.5f
    val zoneMinGap = density * 3f
}
