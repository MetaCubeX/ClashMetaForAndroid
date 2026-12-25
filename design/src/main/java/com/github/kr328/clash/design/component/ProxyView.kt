package com.github.kr328.clash.design.component

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import com.github.kr328.clash.common.compat.getDrawableCompat

class ProxyView(
    context: Context,
    private val defaultConfig: ProxyViewConfig,
) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val measureRect = Rect()

    private var cachedMeasureTextSize: Float = -1f
    private var cachedTextHeight: Int = 0

    // Cached text shaping results to avoid repeated HarfBuzz breakText/getTextBounds per draw frame.
    private var layoutWidth: Int = -1
    private var layoutTextSize: Float = -1f
    private var layoutPadding: Float = -1f
    private var layoutContentPadding: Float = -1f
    private var layoutTextMargin: Float = -1f
    private var layoutTitle: String? = null
    private var layoutSubtitle: String? = null
    private var layoutDelayText: String? = null
    private var cachedDelayCount: Int = 0
    private var cachedDelayWidth: Int = 0
    private var cachedTitleCount: Int = 0
    private var cachedSubtitleCount: Int = 0
    private var cachedTextOffset: Float = 0f

    private var appliedProxyLine: Int = -1

    init {
        background = context.getDrawableCompat(defaultConfig.clickableBackground)

        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val cfg = state?.config ?: defaultConfig
                if (cfg.proxyLine == 1) {
                    outline.setRect(0, 0, view.width, view.height)
                } else {
                    val pad = cfg.layoutPadding.toInt()
                    outline.setRoundRect(
                        pad,
                        pad,
                        (view.width - pad).coerceAtLeast(pad),
                        (view.height - pad).coerceAtLeast(pad),
                        cfg.cardRadius
                    )
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            outlineAmbientShadowColor = defaultConfig.shadow
            outlineSpotShadowColor = defaultConfig.shadow
        }

        applyCardMode(defaultConfig)
    }

    var state: ProxyViewState? = null
        set(value) {
            field = value
            if (value != null) {
                applyCardMode(value.config)
            }
        }

    constructor(context: Context) : this(context, ProxyViewConfig(context, 2))

    private fun applyCardMode(cfg: ProxyViewConfig) {
        val line = cfg.proxyLine
        if (appliedProxyLine == line) return
        appliedProxyLine = line

        if (line == 1) {
            clipToOutline = false
            elevation = 0f
        } else {
            clipToOutline = true
            elevation = cfg.cardElevation
        }
        invalidateOutline()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateOutline()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val state = state ?: return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val cfg = state.config
        applyCardMode(cfg)

        val width = when (MeasureSpec.getMode(widthMeasureSpec)) {
            MeasureSpec.UNSPECIFIED ->
                resources.displayMetrics.widthPixels
            MeasureSpec.AT_MOST, MeasureSpec.EXACTLY ->
                MeasureSpec.getSize(widthMeasureSpec)
            else ->
                throw IllegalArgumentException("invalid measure spec")
        }

        val ts = cfg.textSize
        if (cachedMeasureTextSize != ts) {
            cachedMeasureTextSize = ts
            textPaint.textSize = ts
            textPaint.getTextBounds("Stub!", 0, 1, measureRect)
            cachedTextHeight = measureRect.height()
        }

        val exceptHeight = (cfg.layoutPadding * 2 +
                cfg.contentPadding * 2 +
                cachedTextHeight * 2 +
                cfg.textMargin).toInt()

        val height = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.UNSPECIFIED ->
                exceptHeight
            MeasureSpec.AT_MOST, MeasureSpec.EXACTLY ->
                exceptHeight.coerceAtMost(MeasureSpec.getSize(heightMeasureSpec))
            else ->
                throw IllegalArgumentException("invalid measure spec")
        }

        setMeasuredDimension(width, height)
    }

    override fun draw(canvas: Canvas) {
        val state = state ?: return super.draw(canvas)
        val cfg = state.config
        applyCardMode(cfg)

        if (state.update(false)) {
            postInvalidateOnAnimation()
        }

        val width = width.toFloat()
        val height = height.toFloat()

        bgPaint.color = state.background

        if (cfg.proxyLine == 1) {
            canvas.drawRect(0f, 0f, width, height, bgPaint)
        } else {
            val pad = cfg.layoutPadding
            val radius = cfg.cardRadius
            canvas.drawRoundRect(
                pad,
                pad,
                width - pad,
                height - pad,
                radius,
                radius,
                bgPaint
            )
        }

        super.draw(canvas)
    }

    private fun ensureTextLayout(state: ProxyViewState, viewWidth: Int) {
        val cfg = state.config
        val ts = cfg.textSize
        val pad = cfg.layoutPadding
        val contentPad = cfg.contentPadding
        val textMargin = cfg.textMargin
        val title = state.title
        val subtitle = state.subtitle
        val delayText = state.delayText

        if (layoutWidth == viewWidth &&
            layoutTextSize == ts &&
            layoutPadding == pad &&
            layoutContentPadding == contentPad &&
            layoutTextMargin == textMargin &&
            layoutTitle == title &&
            layoutSubtitle == subtitle &&
            layoutDelayText == delayText
        ) {
            return
        }

        layoutWidth = viewWidth
        layoutTextSize = ts
        layoutPadding = pad
        layoutContentPadding = contentPad
        layoutTextMargin = textMargin
        layoutTitle = title
        layoutSubtitle = subtitle
        layoutDelayText = delayText

        textPaint.textSize = ts

        val availableWidth = (viewWidth - pad * 2 - contentPad * 2).coerceAtLeast(0f)

        if (delayText.isEmpty()) {
            cachedDelayCount = 0
            cachedDelayWidth = 0
        } else {
            cachedDelayCount = textPaint.breakText(delayText, false, availableWidth, null)
            textPaint.getTextBounds(delayText, 0, cachedDelayCount, measureRect)
            cachedDelayWidth = measureRect.width()
        }

        val mainTextWidth = (availableWidth - cachedDelayWidth - textMargin * 2).coerceAtLeast(0f)

        cachedTitleCount = if (title.isEmpty()) {
            0
        } else {
            textPaint.breakText(title, false, mainTextWidth, null)
        }

        cachedSubtitleCount = if (subtitle.isEmpty()) {
            0
        } else {
            textPaint.breakText(subtitle, false, mainTextWidth, null)
        }

        cachedTextOffset = (textPaint.descent() + textPaint.ascent()) / 2f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val state = state ?: return
        val cfg = state.config

        ensureTextLayout(state, width)

        val widthF = width.toFloat()
        val heightF = height.toFloat()
        val pad = cfg.layoutPadding
        val contentPad = cfg.contentPadding

        textPaint.textSize = cfg.textSize
        textPaint.color = state.controls

        if (cachedDelayCount > 0) {
            val x = widthF - pad - contentPad - cachedDelayWidth
            val y = heightF / 2f - cachedTextOffset
            canvas.drawText(state.delayText, 0, cachedDelayCount, x, y, textPaint)
        }

        val textX = pad + contentPad
        val innerHeight = heightF - pad * 2

        if (cachedTitleCount > 0) {
            val y = pad + innerHeight / 3f - cachedTextOffset
            canvas.drawText(state.title, 0, cachedTitleCount, textX, y, textPaint)
        }

        if (cachedSubtitleCount > 0) {
            val y = pad + innerHeight / 3f * 2f - cachedTextOffset
            canvas.drawText(state.subtitle, 0, cachedSubtitleCount, textX, y, textPaint)
        }
    }
}