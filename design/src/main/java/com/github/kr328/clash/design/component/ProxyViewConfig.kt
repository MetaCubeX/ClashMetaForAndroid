package com.github.kr328.clash.design.component

import android.content.Context
import android.graphics.Color
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.getPixels
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.design.util.resolveThemedResourceId

class ProxyViewConfig(val context: Context, var proxyLine: Int) {
    private val colorSurface = context.resolveThemedColor(com.google.android.material.R.attr.colorSurface)

    val clickableBackground =
        context.resolveThemedResourceId(android.R.attr.selectableItemBackground)

    val selectedControl = context.resolveThemedColor(com.google.android.material.R.attr.colorOnPrimary)
    val selectedBackground = context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)

    val unselectedControl = context.resolveThemedColor(com.google.android.material.R.attr.colorOnSurface)
    val unselectedBackground: Int
        get() = if (proxyLine == 1) Color.TRANSPARENT else colorSurface

    // Pre-resolve dimension pixels once to avoid synchronized Resources lookups on every measure/draw.
    private val contentPaddingGrid2 = context.getPixels(R.dimen.proxy_content_padding).toFloat()
    private val contentPaddingGrid3 = context.getPixels(R.dimen.proxy_content_padding_grid3).toFloat()
    private val textMarginGrid2 = context.getPixels(R.dimen.proxy_text_margin).toFloat()
    private val textMarginGrid3 = context.getPixels(R.dimen.proxy_text_margin_grid3).toFloat()
    private val textSizeGrid2 = context.getPixels(R.dimen.proxy_text_size).toFloat()
    private val textSizeGrid3 = context.getPixels(R.dimen.proxy_text_size_grid3).toFloat()

    val layoutPadding = context.getPixels(R.dimen.proxy_layout_padding).toFloat()
    val contentPadding: Float
        get() = if (proxyLine == 2) contentPaddingGrid2 else contentPaddingGrid3
    val textMargin: Float
        get() = if (proxyLine == 2) textMarginGrid2 else textMarginGrid3
    val textSize: Float
        get() = if (proxyLine == 2) textSizeGrid2 else textSizeGrid3

    val shadow = Color.argb(
        0x15,
        Color.red(Color.DKGRAY),
        Color.green(Color.DKGRAY),
        Color.blue(Color.DKGRAY),
    )

    val cardRadius = context.getPixels(R.dimen.proxy_card_radius).toFloat()
    var cardOffset = context.getPixels(R.dimen.proxy_card_offset).toFloat()
    val cardElevation = context.resources.displayMetrics.density * 1.5f
}