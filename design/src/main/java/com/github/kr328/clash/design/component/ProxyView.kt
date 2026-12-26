package com.github.kr328.clash.design.component

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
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
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = MEDIUM_TYPEFACE
    }
    private val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val delayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = MEDIUM_TYPEFACE
    }

    private val titleFm = Paint.FontMetrics()
    private val subtitleFm = Paint.FontMetrics()

    private var cachedMeasureTitleSize: Float = -1f
    private var cachedMeasureSubtitleSize: Float = -1f
    private var cachedTitleLineHeight: Float = 0f
    private var cachedTitleAscent: Float = 0f
    private var cachedTitleEllipsisWidth: Float = 0f
    private var cachedSubtitleLineHeight: Float = 0f
    private var cachedSubtitleAscent: Float = 0f
    private var cachedSubtitleEllipsisWidth: Float = 0f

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

        // Flat bordered cards avoid 16-21 per-frame HWUI shadow meshes during 120Hz grid scrolling.
        elevation = 0f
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

        clipToOutline = line != 1
        invalidateOutline()
    }

    private fun ensureFontMetrics(cfg: ProxyViewConfig) {
        val titleSize = cfg.textSize
        val subSize = cfg.subtitleTextSize
        if (cachedMeasureTitleSize != titleSize) {
            cachedMeasureTitleSize = titleSize
            titlePaint.textSize = titleSize
            titlePaint.getFontMetrics(titleFm)
            cachedTitleAscent = titleFm.ascent
            cachedTitleLineHeight = titleFm.descent - titleFm.ascent
            cachedTitleEllipsisWidth = titlePaint.measureText(ELLIPSIS)
        }
        if (cachedMeasureSubtitleSize != subSize) {
            cachedMeasureSubtitleSize = subSize
            subtitlePaint.textSize = subSize
            delayPaint.textSize = subSize
            subtitlePaint.getFontMetrics(subtitleFm)
            cachedSubtitleAscent = subtitleFm.ascent
            cachedSubtitleLineHeight = subtitleFm.descent - subtitleFm.ascent
            cachedSubtitleEllipsisWidth = subtitlePaint.measureText(ELLIPSIS)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateOutline()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val state = state ?: return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val cfg = state.config
        if (appliedProxyLine != cfg.proxyLine) {
            applyCardMode(cfg)
        }
        ensureFontMetrics(cfg)

        val width = when (MeasureSpec.getMode(widthMeasureSpec)) {
            MeasureSpec.UNSPECIFIED ->
                resources.displayMetrics.widthPixels
            MeasureSpec.AT_MOST, MeasureSpec.EXACTLY ->
                MeasureSpec.getSize(widthMeasureSpec)
            else ->
                throw IllegalArgumentException("invalid measure spec")
        }

        // Uniform height per layout mode keeps GridLayoutManager rows perfectly aligned while
        // giving 2-line title + 2-line subtitle room to display full node & active-group names.
        val exceptHeight = if (cfg.proxyLine == 1) {
            (cfg.verticalPaddingRelaxed * 2f +
                    cachedTitleLineHeight +
                    cachedSubtitleLineHeight +
                    cfg.zoneMinGap * 1.5f).toInt()
        } else {
            (cfg.layoutPadding * 2f +
                    cfg.verticalPaddingCompact * 2f +
                    cachedTitleLineHeight * 2f +
                    cachedSubtitleLineHeight * 2f +
                    cfg.zoneMinGap).toInt()
        }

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
        if (appliedProxyLine != cfg.proxyLine) {
            applyCardMode(cfg)
        }

        if (state.update(false)) {
            postInvalidateOnAnimation()
        }

        val widthF = width.toFloat()
        val heightF = height.toFloat()

        bgPaint.color = state.background

        if (cfg.proxyLine == 1) {
            canvas.drawRect(0f, 0f, widthF, heightF, bgPaint)
            if (!state.selected) {
                borderPaint.color = cfg.unselectedBorderColor
                borderPaint.strokeWidth = cfg.borderStrokeWidth
                val y = heightF - cfg.borderStrokeWidth / 2f
                canvas.drawLine(cfg.contentPadding, y, widthF - cfg.contentPadding, y, borderPaint)
            }
        } else {
            val pad = cfg.layoutPadding
            val radius = cfg.cardRadius
            canvas.drawRoundRect(
                pad,
                pad,
                widthF - pad,
                heightF - pad,
                radius,
                radius,
                bgPaint
            )
            if (!state.selected) {
                val inset = pad + cfg.borderStrokeWidth / 2f
                borderPaint.color = cfg.unselectedBorderColor
                borderPaint.strokeWidth = cfg.borderStrokeWidth
                canvas.drawRoundRect(
                    inset,
                    inset,
                    widthF - inset,
                    heightF - inset,
                    radius,
                    radius,
                    borderPaint
                )
            }
        }

        super.draw(canvas)
    }

    private fun fitWithEllipsis(
        text: String,
        paint: Paint,
        maxWidth: Float,
        ellipsisWidth: Float,
    ): String {
        if (text.isEmpty() || maxWidth <= 0f) return ""
        val fullCount = paint.breakText(text, true, maxWidth, null)
        if (fullCount >= text.length) return text

        val avail = (maxWidth - ellipsisWidth).coerceAtLeast(0f)
        val cut = paint.breakText(text, true, avail, null)
        return if (cut <= 0) ELLIPSIS else text.substring(0, cut).trimEnd() + ELLIPSIS
    }

    private fun findSmartBreak(text: String, maxFit: Int): Int {
        val minIdx = (maxFit * 0.50f).toInt().coerceAtLeast(1)
        // Prefer breaking right before opening delimiters so "(Hy2/TUIC5)" stays intact on line 2.
        for (i in maxFit downTo minIdx) {
            if (i < text.length) {
                val ch = text[i]
                if (ch == '(' || ch == '（' || ch == '[' || ch == '【') {
                    return i
                }
            }
        }
        // Otherwise prefer breaking right after natural word/token separators.
        for (i in (maxFit - 1) downTo minIdx) {
            val ch = text[i]
            if (ch == ' ' || ch == '-' || ch == '_' || ch == '/' || ch == '·') {
                return i + 1
            }
        }
        return maxFit
    }

    private fun ensureTextLayout(state: ProxyViewState, viewWidth: Int) {
        val cfg = state.config
        ensureFontMetrics(cfg)

        val proxyLine = cfg.proxyLine
        val titleSize = cfg.textSize
        val subSize = cfg.subtitleTextSize
        val title = state.title
        val subtitle = state.subtitle
        val delayText = state.delayText

        // Fast hit on per-proxy cached layout — zero HarfBuzz JNI shaping calls when views recycle.
        if (state.layoutWidth == viewWidth &&
            state.layoutProxyLine == proxyLine &&
            state.layoutTitleSize == titleSize &&
            state.layoutSubtitleSize == subSize &&
            state.layoutTitle == title &&
            state.layoutSubtitle == subtitle &&
            state.layoutDelayText == delayText
        ) {
            return
        }

        state.layoutWidth = viewWidth
        state.layoutProxyLine = proxyLine
        state.layoutTitleSize = titleSize
        state.layoutSubtitleSize = subSize
        state.layoutTitle = title
        state.layoutSubtitle = subtitle
        state.layoutDelayText = delayText

        val availableWidth = (viewWidth - cfg.layoutPadding * 2f - cfg.contentPadding * 2f)
            .coerceAtLeast(0f)

        val delayW = if (delayText.isEmpty()) 0f else delayPaint.measureText(delayText)
        state.cachedDelayWidth = delayW
        val delayReserve = if (delayW > 0f) delayW + cfg.textMargin else 0f
        val footerTextWidth = (availableWidth - delayReserve).coerceAtLeast(0f)

        if (proxyLine == 1) {
            state.titleLine1 = fitWithEllipsis(title, titlePaint, footerTextWidth, cachedTitleEllipsisWidth)
            state.titleLine2 = ""
            state.subLine1 = fitWithEllipsis(subtitle, subtitlePaint, footerTextWidth, cachedSubtitleEllipsisWidth)
            state.subLine2 = ""
            return
        }

        // Grid cards (2-col / 3-col): title owns 100% of card width and wraps up to 2 clean lines.
        if (title.isEmpty() || availableWidth <= 0f) {
            state.titleLine1 = ""
            state.titleLine2 = ""
        } else {
            val firstFit = titlePaint.breakText(title, true, availableWidth, null)
            if (firstFit >= title.length) {
                state.titleLine1 = title
                state.titleLine2 = ""
            } else {
                val split = findSmartBreak(title, firstFit)
                state.titleLine1 = title.substring(0, split).trimEnd()
                val remainder = title.substring(split).trimStart()
                state.titleLine2 = fitWithEllipsis(remainder, titlePaint, availableWidth, cachedTitleEllipsisWidth)
            }
        }

        // Subtitle shares the bottom baseline with delay; if too wide for 1 line beside delay,
        // expand cleanly to 2 lines (preferring a semantic split on " · " for group targets).
        if (subtitle.isEmpty() || availableWidth <= 0f) {
            state.subLine1 = ""
            state.subLine2 = ""
        } else if (subtitlePaint.measureText(subtitle) <= footerTextWidth) {
            state.subLine1 = subtitle
            state.subLine2 = ""
        } else {
            val sepIdx = subtitle.indexOf(" · ")
            if (sepIdx > 0) {
                val head = subtitle.substring(0, sepIdx)
                val tail = subtitle.substring(sepIdx + 3)
                if (subtitlePaint.measureText(head) <= availableWidth &&
                    subtitlePaint.measureText(tail) <= footerTextWidth
                ) {
                    state.subLine1 = head
                    state.subLine2 = tail
                    return
                }
            }
            val firstFit = subtitlePaint.breakText(subtitle, true, availableWidth, null)
            if (firstFit >= subtitle.length) {
                state.subLine1 = subtitle
                state.subLine2 = ""
            } else {
                val split = findSmartBreak(subtitle, firstFit)
                state.subLine1 = subtitle.substring(0, split).trimEnd()
                val remainder = subtitle.substring(split).trimStart()
                state.subLine2 = fitWithEllipsis(remainder, subtitlePaint, footerTextWidth, cachedSubtitleEllipsisWidth)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val state = state ?: return
        val cfg = state.config

        ensureTextLayout(state, width)

        val widthF = width.toFloat()
        val heightF = height.toFloat()
        val pad = cfg.layoutPadding
        val textX = pad + cfg.contentPadding

        val t1 = state.titleLine1
        val t2 = state.titleLine2
        val s1 = state.subLine1
        val s2 = state.subLine2
        val delayW = state.cachedDelayWidth

        titlePaint.color = state.controls
        subtitlePaint.color = state.subtitleControl
        delayPaint.color = state.delayControl

        if (cfg.proxyLine == 1) {
            val totalTextH = cachedTitleLineHeight + cfg.zoneMinGap * 1.5f + cachedSubtitleLineHeight
            val topY = (heightF - totalTextH) / 2f
            if (t1.isNotEmpty()) {
                canvas.drawText(t1, textX, topY - cachedTitleAscent, titlePaint)
            }
            if (s1.isNotEmpty()) {
                val subTop = topY + cachedTitleLineHeight + cfg.zoneMinGap * 1.5f
                canvas.drawText(s1, textX, subTop - cachedSubtitleAscent, subtitlePaint)
            }
            if (delayW > 0f) {
                val delayX = widthF - pad - cfg.contentPadding - delayW
                val delayBaseline = heightF / 2f - (subtitleFm.ascent + subtitleFm.descent) / 2f
                canvas.drawText(state.delayText, delayX, delayBaseline, delayPaint)
            }
            return
        }

        val titleLines = (if (t1.isNotEmpty()) 1 else 0) + (if (t2.isNotEmpty()) 1 else 0)
        val subLines = (if (s1.isNotEmpty()) 1 else 0) + (if (s2.isNotEmpty()) 1 else 0)
        val totalLines = titleLines + subLines

        val verticalPad = when {
            totalLines >= 4 -> cfg.verticalPaddingCompact
            totalLines == 3 -> cfg.verticalPaddingBalanced
            else -> cfg.verticalPaddingRelaxed
        }

        val innerTop = pad + verticalPad
        val innerBottom = heightF - pad - verticalPad

        // Draw title lines anchored from the top of the card.
        if (t1.isNotEmpty()) {
            val y1 = innerTop - cachedTitleAscent
            canvas.drawText(t1, textX, y1, titlePaint)
            if (t2.isNotEmpty()) {
                val y2 = innerTop + cachedTitleLineHeight - cachedTitleAscent
                canvas.drawText(t2, textX, y2, titlePaint)
            }
        }

        // Draw subtitle lines anchored to the bottom of the card.
        val bottomBaseline = innerBottom - cachedSubtitleLineHeight - cachedSubtitleAscent
        if (s2.isNotEmpty()) {
            val subY1 = innerBottom - cachedSubtitleLineHeight * 2f - cachedSubtitleAscent
            canvas.drawText(s1, textX, subY1, subtitlePaint)
            canvas.drawText(s2, textX, bottomBaseline, subtitlePaint)
        } else if (s1.isNotEmpty()) {
            canvas.drawText(s1, textX, bottomBaseline, subtitlePaint)
        }

        // Draw color-coded delay badge flush-right on the bottom baseline.
        if (delayW > 0f) {
            val delayX = widthF - pad - cfg.contentPadding - delayW
            canvas.drawText(state.delayText, delayX, bottomBaseline, delayPaint)
        }
    }

    companion object {
        private const val ELLIPSIS = "…"
        private val MEDIUM_TYPEFACE: Typeface =
            Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
}
