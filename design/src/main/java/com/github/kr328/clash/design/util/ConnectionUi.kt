package com.github.kr328.clash.design.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.os.*
import android.view.*
import android.view.ViewGroup.LayoutParams.*
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.annotation.*
import androidx.core.content.getSystemService
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.*
import com.github.kr328.clash.core.model.ConnectionItem
import com.github.kr328.clash.design.view.ActivityBarLayout
import kotlinx.coroutines.*
import java.util.Locale

internal const val DETAIL_STYLE_NORMAL = 0
internal const val DETAIL_STYLE_MEDIUM = 1
internal const val DETAIL_STYLE_ACCENT = 2
internal const val DETAIL_STYLE_MONO = 3
private val SANS_MEDIUM: Typeface by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }

internal class ConnectionPalette(context: Context) {
    val density = context.resources.displayMetrics.density
    val colorOnSurface = context.resolveThemedColor(com.google.android.material.R.attr.colorOnSurface)
    val isDark = ColorUtils.calculateLuminance(context.resolveThemedColor(com.google.android.material.R.attr.colorSurface)) < 0.5

    // Cohesive CMFA Sapphire-Blue & Indigo-Violet palette (zero green).
    val download = pick(0xFF60A5FA, 0xFF2563EB)
    val upload = pick(0xFFA78BFA, 0xFF6366F1)
    val chainAccent = if (isDark) download else context.resolveThemedColor(androidx.appcompat.R.attr.colorPrimary)
    val pageCanvas = pick(0xFF121212, 0xFFF3F6FA)
    val cardBg = pick(0xFF1C212B, 0xFFFFFFFF)
    val cardStroke = pick(0xFF2B3342, 0xFFE3E8F0)
    val sheetInsetBg = pick(0xFF252B37, 0xFFF6F8FC)
    val sheetInsetStroke = pick(0xFF323B4D, 0xFFE5EAF2)
    val hairline = pick(0xFF2A3241, 0xFFE8EDF5)
    val idleBar = pick(0xFF333D4F, 0xFFD0D9E8)
    val mutedText = pick(0xFF94A3B8, 0xFF64748B)
    val closeIcon = pick(0xFF7B899E, 0xFF8A96A8)
    val tonalBtnBg = pick(0xFF252D3D, 0xFFEEF2F8)
    val tonalBtnText = pick(0xFFD6E2F5, 0xFF1E3A5F)
    val danger = pick(0xFFF87171, 0xFFDC2626)
    val dangerTonalBg = alpha(danger, 38, 28)

    private fun pick(dark: Long, light: Long) = (if (isDark) dark else light).toInt()
    fun dp(v: Float) = (density * v).toInt()
    fun alpha(color: Int, darkAlpha: Int, lightAlpha: Int) = ColorUtils.setAlphaComponent(color, if (isDark) darkAlpha else lightAlpha)
    fun protocolAccent(network: String) = when (network.uppercase(Locale.US)) { "TCP" -> download; "UDP" -> upload; else -> mutedText }

    fun roundedRect(bg: Int, stroke: Int = Color.TRANSPARENT, radiusDp: Float = 12f, strokeDp: Float = 0.9f) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE; cornerRadius = density * radiusDp; setColor(bg)
        if (stroke != Color.TRANSPARENT) setStroke(dp(strokeDp).coerceAtLeast(1), stroke)
    }

    fun styleStatusPill(bg: GradientDrawable, view: TextView, active: Boolean) {
        bg.setColor(if (active) alpha(download, 38, 24) else pick(0xFF262E3D, 0xFFEEF2F7))
        bg.setStroke(if (active) dp(0.75f).coerceAtLeast(1) else 0, if (active) alpha(download, 88, 56) else Color.TRANSPARENT)
        view.setTextColor(if (active) download else mutedText)
    }

    fun cardRipple(radiusDp: Float = 14f) = RippleDrawable(
        ColorStateList.valueOf(alpha(colorOnSurface, 34, 22)),
        roundedRect(cardBg, cardStroke, radiusDp, 1f),
        roundedRect(Color.WHITE, radiusDp = radiusDp),
    )

    fun insetHairline(insetDp: Float): InsetDrawable {
        val line = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; setSize(0, dp(0.65f).coerceAtLeast(1)); setColor(hairline) }
        val px = dp(insetDp)
        return InsetDrawable(line, px, 0, px, 0)
    }
}

internal val Context.isActivityAlive: Boolean
    get() {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return !c.isFinishing && !c.isDestroyed
            c = c.baseContext
        }
        return true
    }

internal fun Context.resolveColorStateList(@AttrRes attr: Int, fallback: Int): ColorStateList {
    val a = obtainStyledAttributes(intArrayOf(attr))
    return try { a.getColorStateList(0) ?: ColorStateList.valueOf(fallback) } finally { a.recycle() }
}

private fun Context.uiText(sizeSp: Float, color: ColorStateList, medium: Boolean = false, mono: Boolean = false, tnum: Boolean = false) =
    TextView(this).apply {
        textSize = sizeSp; setTextColor(color)
        if (medium) typeface = SANS_MEDIUM else if (mono) typeface = Typeface.MONOSPACE
        if (tnum) fontFeatureSettings = "tnum"
    }

private fun lp(w: Int, h: Int, weight: Float = 0f, top: Int = 0) = LinearLayout.LayoutParams(w, h, weight).apply { topMargin = top }
private fun LinearLayout.addDivider(p: ConnectionPalette, hDp: Float) =
    addView(View(context).apply { setBackgroundColor(p.hairline) }, lp(p.dp(1f).coerceAtLeast(1), p.dp(hDp)))

// Zero-child sentinel Job completes synchronously inside Design.cancel() before super.onDestroy()
// even when sibling Dispatchers.Default jobs (e.g. DiffUtil) are still finishing.
internal fun CoroutineScope.doOnDestroyMain(block: () -> Unit) {
    Job(coroutineContext[Job]).invokeOnCompletion {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else Handler(Looper.getMainLooper()).post(block)
    }
}

internal fun EditText.setSearchVisible(visible: Boolean, animated: Boolean = false) {
    animate().cancel()
    if (!visible) {
        context.getSystemService<InputMethodManager>()?.hideSoftInputFromWindow(windowToken, 0)
        clearFocus(); setText("")
    }
    if (!animated) {
        alpha = 1f; translationY = 0f; visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) requestFocus()
        return
    }
    val slide = -resources.displayMetrics.density * 8f
    if (visible) { alpha = 0f; translationY = slide; visibility = View.VISIBLE; requestFocus() }
    animate().alpha(if (visible) 1f else 0f).translationY(if (visible) 0f else slide)
        .setDuration(if (visible) 180L else 140L).setInterpolator(DecelerateInterpolator())
        .withEndAction { if (!visible) { visibility = View.GONE; alpha = 1f; translationY = 0f } }.start()
}

internal fun RecyclerView.setupFastList(adapter: RecyclerView.Adapter<*>, bar: ActivityBarLayout, animator: RecyclerView.ItemAnimator? = null) {
    layoutManager = LinearLayoutManager(context); this.adapter = adapter; itemAnimator = animator
    setHasFixedSize(true); setItemViewCacheSize(8); recycledViewPool.setMaxRecycledViews(0, 16)
    bindAppBarElevation(bar)
}

internal fun LinearLayout.addStatColumn(p: ConnectionPalette, @StringRes labelRes: Int, divider: Boolean): TextView {
    if (divider) addDivider(p, 22f)
    val valueView = context.uiText(12.5f, context.resolveColorStateList(androidx.appcompat.R.attr.colorControlNormal, p.colorOnSurface), medium = true, tnum = true)
    addView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        addView(context.uiText(10.5f, ColorStateList.valueOf(p.mutedText)).apply { setText(labelRes) }, lp(WRAP_CONTENT, WRAP_CONTENT))
        addView(valueView, lp(WRAP_CONTENT, WRAP_CONTENT, top = p.dp(2f)))
    }, lp(0, WRAP_CONTENT, 1f))
    return valueView
}

internal fun LinearLayout.addLiveMetricColumn(p: ConnectionPalette, label: String, accent: Int, divider: Boolean): Pair<TextView, TextView> {
    if (divider) addDivider(p, 44f)
    val speedView = context.uiText(18f, ColorStateList.valueOf(p.colorOnSurface), medium = true, tnum = true)
    val totalView = context.uiText(11.5f, context.resolveColorStateList(android.R.attr.textColorSecondary, p.mutedText), tnum = true)
    addView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        if (divider) setPaddingRelative(p.dp(14f), 0, 0, 0) else setPaddingRelative(0, 0, p.dp(10f), 0)
        addView(context.uiText(11.5f, ColorStateList.valueOf(accent), medium = true).apply { text = label }, lp(WRAP_CONTENT, WRAP_CONTENT))
        addView(speedView, lp(WRAP_CONTENT, WRAP_CONTENT, top = p.dp(3f)))
        addView(totalView, lp(WRAP_CONTENT, WRAP_CONTENT, top = p.dp(2f)))
    }, lp(0, WRAP_CONTENT, 1f))
    return speedView to totalView
}

internal fun LinearLayout.addDetailRow(p: ConnectionPalette, @StringRes labelRes: Int, style: Int = DETAIL_STYLE_NORMAL, onClick: () -> Unit): Pair<View, TextView> {
    val accent = style == DETAIL_STYLE_ACCENT
    val valueColor = ColorStateList.valueOf(if (accent) p.chainAccent else p.colorOnSurface)
    val valueView = context.uiText(if (style == DETAIL_STYLE_MONO) 12f else 13f, valueColor, medium = style == DETAIL_STYLE_MEDIUM || accent, mono = style == DETAIL_STYLE_MONO)
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; background = context.selectableItemBackground; isClickable = true; isFocusable = true
        setPaddingRelative(p.dp(14f), p.dp(9f), p.dp(14f), p.dp(9f)); setOnClickListener { onClick() }
        addView(context.uiText(11f, context.resolveColorStateList(android.R.attr.textColorSecondary, p.mutedText)).apply { setText(labelRes) }, lp(WRAP_CONTENT, WRAP_CONTENT))
        addView(valueView, lp(MATCH_PARENT, WRAP_CONTENT, top = p.dp(2f)))
    }
    addView(row, lp(MATCH_PARENT, WRAP_CONTENT))
    return row to valueView
}

internal fun formatProtocol(item: ConnectionItem): String {
    val net = item.network.uppercase(Locale.US)
    return if (net.isNotEmpty() && item.type.isNotEmpty()) "$net · ${item.type}" else net.ifEmpty { item.type }
}
