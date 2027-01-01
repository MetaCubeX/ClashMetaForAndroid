package com.github.kr328.clash.design.component

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.Build
import android.util.*
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import com.github.kr328.clash.design.util.ConnectionPalette
import com.github.kr328.clash.design.util.formatByteSpeed
import kotlin.math.*

/**
 * Continuous 120Hz scrolling dual-series live traffic sparkline (zero allocations in [onDraw]).
 *
 * On Android 10+ (API 29+, Skia HWUI), renders the smooth cubic Bezier curve and vertical gradient
 * fill using pre-allocated GPU vertex strips (`drawVertices`) and line segments (`drawLines`)
 * instead of mutating `Path` objects every 1000ms. This avoids Skia's software path-mask texture
 * cache growing during live monitoring while keeping identical visuals.
 * On Android 5.0–9 (API 21–28), falls back to the classic `Path` + `LinearGradient` pipeline
 * for full compatibility with legacy HWUI.
 */
class TrafficSparklineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val useGpuPrimitives = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    private val palette = ConnectionPalette(context)
    private val density = palette.density
    private val scaleTextSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, context.resources.displayMetrics)
    val downloadColor = palette.download
    val uploadColor = palette.upload

    private val xs = FloatArray(BUFFER_SIZE)
    private var head = 0
    private var midGridLines = FloatArray(0)
    private var midGridLineCount = 0

    private val dashedGridPaint = strokePaint((density * 0.75f).coerceAtLeast(1f), palette.alpha(palette.colorOnSurface, 34, 24), false)
    private val baselinePaint = strokePaint((density * 0.85f).coerceAtLeast(1f), palette.alpha(palette.colorOnSurface, 42, 30), true)
    private val scaleLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = scaleTextSizePx; textAlign = Paint.Align.RIGHT; color = palette.alpha(palette.colorOnSurface, 132, 118)
    }
    private val vertexFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE }
    private val downSeries = Series(downloadColor, 2.0f, if (palette.isDark) 78 else 62)
    private val upSeries = Series(uploadColor, 1.5f, if (palette.isDark) 54 else 42)
    private val labelYOffset = scaleTextSizePx.coerceAtLeast(density * 10f)

    private var fromScale = MIN_SCALE; private var toScale = MIN_SCALE
    private var displayScale = MIN_SCALE; private var builtPathScale = MIN_SCALE
    private var scrollFraction = 1f; private var paused = false
    private var allZero = true; private var drawnFlatZero = false; private var pathsDirty = true
    private var leftX = 0f; private var rightX = 0f; private var topY = 0f; private var bottomY = 0f
    private var plotH = 1f; private var stepX = 0f
    private var cachedPeakBytes = MIN_SCALE.toLong()
    private var cachedPeakLabel = formatByteSpeed(MIN_SCALE.toLong())

    private val scrollAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = POLL_INTERVAL_MS; interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            val t = anim.animatedValue as Float; scrollFraction = t; val inv = 1f - t
            displayScale = fromScale + (toScale - fromScale) * (1f - inv * inv * inv); invalidate()
        }
    }

    fun push(downSpeed: Long, upSpeed: Long) {
        downSeries.samples[head] = downSpeed.coerceAtLeast(0L).toFloat()
        upSeries.samples[head] = upSpeed.coerceAtLeast(0L).toFloat()
        head = (head + 1) % BUFFER_SIZE
        var rawMax = 0f
        for (i in 0 until BUFFER_SIZE) rawMax = max(rawMax, max(downSeries.samples[i], upSeries.samples[i]))
        allZero = rawMax == 0f
        if (allZero) {
            val wasAboveMin = displayScale > MIN_SCALE * 1.001f || toScale > MIN_SCALE * 1.001f
            resetScaleToMin()
            if (updatePeakLabel(MIN_SCALE.toLong()) || wasAboveMin) drawnFlatZero = false
            if (!drawnFlatZero) invalidate()
            return
        }
        drawnFlatZero = false; pathsDirty = true
        val targetScale = max(rawMax * 1.15f, MIN_SCALE)
        fromScale = displayScale
        toScale = if (targetScale >= displayScale) targetScale else {
            val decayed = max(displayScale * 0.78f + targetScale * 0.22f, MIN_SCALE)
            if ((decayed - targetScale) <= targetScale * 0.03f) targetScale else decayed
        }
        updatePeakLabel(toScale.roundToLong().coerceAtLeast(MIN_SCALE.toLong()))
        scrollAnimator.cancel()
        if (!paused && isAttachedToWindow && visibility == VISIBLE && windowVisibility == VISIBLE) {
            scrollFraction = 0f; scrollAnimator.start()
        } else {
            scrollFraction = 1f; displayScale = toScale; invalidate()
        }
    }

    fun reset() {
        head = 0; allZero = true; drawnFlatZero = false; builtPathScale = MIN_SCALE
        resetScaleToMin(); updatePeakLabel(MIN_SCALE.toLong())
        downSeries.samples.fill(0f); upSeries.samples.fill(0f); invalidate()
    }

    fun setPaused(paused: Boolean) {
        if (this.paused == paused) return
        this.paused = paused; if (paused) scrollAnimator.cancel()
        val target = if (paused) 0.42f else 1.0f
        animate().cancel()
        if (isAttachedToWindow) animate().alpha(target).setDuration(180L).start() else alpha = target
    }

    fun cancelAnimations() { scrollAnimator.cancel(); animate().cancel(); alpha = if (paused) 0.42f else 1.0f }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        drawnFlatZero = false; pathsDirty = true
        if (w <= 0 || h <= 0) return
        leftX = paddingLeft.toFloat(); rightX = (w - paddingRight - density * 2f).coerceAtLeast(leftX + 1f)
        topY = labelYOffset + density * 4f; bottomY = (h - density * 3f).coerceAtLeast(topY + 1f)
        plotH = (bottomY - topY).coerceAtLeast(1f); stepX = (rightX - leftX) / (CAPACITY - 1).toFloat()
        for (i in 0 until BUFFER_SIZE) xs[i] = leftX + i * stepX
        val midY = topY + plotH * 0.5f; val dashLen = (density * 3f).coerceAtLeast(2f); val period = dashLen * 2f
        val needed = ((((rightX - leftX) / period).toInt() + 2).coerceAtLeast(1)) * 4
        if (midGridLines.size < needed) midGridLines = FloatArray(needed)
        var out = 0; var x = leftX
        while (x < rightX && out + 3 < midGridLines.size) {
            midGridLines[out++] = x; midGridLines[out++] = midY
            midGridLines[out++] = (x + dashLen).coerceAtMost(rightX); midGridLines[out++] = midY; x += period
        }
        midGridLineCount = out
        downSeries.updateShader(topY, bottomY); upSeries.updateShader(topY, bottomY)
    }

    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); if (visibility != VISIBLE) cancelAnimations() }
    override fun onDetachedFromWindow() { cancelAnimations(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0 || stepX <= 0f) return
        if (midGridLineCount >= 4) canvas.drawLines(midGridLines, 0, midGridLineCount, dashedGridPaint)
        canvas.drawLine(leftX, bottomY, rightX, bottomY, baselinePaint)
        canvas.drawText(cachedPeakLabel, rightX, labelYOffset, scaleLabelPaint)
        if (allZero) {
            canvas.drawLine(leftX, bottomY, rightX, bottomY, downSeries.strokePaint)
            drawnFlatZero = displayScale <= MIN_SCALE * 1.001f && cachedPeakBytes == MIN_SCALE.toLong()
            return
        }
        drawnFlatZero = false
        val scale = displayScale.coerceAtLeast(MIN_SCALE); val ratio = builtPathScale / scale
        if (pathsDirty || ratio < 0.85f || ratio > 1.18f) {
            val buildScale = if (pathsDirty) {
                val maxEnd = max(fromScale, toScale).coerceAtLeast(MIN_SCALE); val targetEnd = toScale.coerceAtLeast(MIN_SCALE)
                if (maxEnd / scale in 0.85f..1.18f && maxEnd / targetEnd in 0.85f..1.18f) maxEnd else scale
            } else scale
            builtPathScale = buildScale; pathsDirty = false
            upSeries.rebuild(buildScale, bottomY, plotH); downSeries.rebuild(buildScale, bottomY, plotH)
        }
        val sy = builtPathScale / scale; val clipPad = density * 2.5f; val save = canvas.save()
        canvas.clipRect(leftX, topY - clipPad, rightX, bottomY + clipPad)
        canvas.translate(-scrollFraction * stepX, 0f)
        if (sy != 1f) canvas.scale(1f, sy, 0f, bottomY)
        upSeries.draw(canvas); downSeries.draw(canvas)
        canvas.restoreToCount(save)
    }

    private fun resetScaleToMin() {
        scrollAnimator.cancel(); scrollFraction = 1f; fromScale = MIN_SCALE; toScale = MIN_SCALE; displayScale = MIN_SCALE; pathsDirty = true
    }

    private fun strokePaint(widthPx: Float, color: Int, round: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = widthPx; this.color = color
        if (round) { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    }

    private fun updatePeakLabel(bytes: Long): Boolean {
        if (bytes == cachedPeakBytes) return false
        cachedPeakBytes = bytes; cachedPeakLabel = formatByteSpeed(bytes); return true
    }

    private inner class Series(private val color: Int, strokeDp: Float, private val fillTopAlpha: Int) {
        val samples = FloatArray(BUFFER_SIZE)
        private val ys = FloatArray(BUFFER_SIZE)
        private val rgb = color and 0x00FFFFFF
        private val fillVerts = if (useGpuPrimitives) FloatArray(CURVE_POINTS * 4) else null
        private val fillColors = if (useGpuPrimitives) IntArray(CURVE_POINTS * 2) else null
        private val linePts = if (useGpuPrimitives) FloatArray(LINE_FLOAT_COUNT) else null
        private val linePath = if (useGpuPrimitives) null else Path()
        private val fillPath = if (useGpuPrimitives) null else Path()
        private val fillPaint = if (useGpuPrimitives) null else Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = strokePaint(density * strokeDp, color, true)

        fun updateShader(topY: Float, bottomY: Float) {
            fillPaint?.shader = LinearGradient(0f, topY, 0f, bottomY, ColorUtils.setAlphaComponent(color, fillTopAlpha), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }

        fun rebuild(scale: Float, bottomY: Float, plotH: Float) {
            for (i in 0 until BUFFER_SIZE) ys[i] = bottomY - (samples[(head + i) % BUFFER_SIZE] / scale).coerceIn(0f, 1f) * plotH
            if (useGpuPrimitives) {
                val fv = fillVerts!!; val fc = fillColors!!; val lp = linePts!!
                var px = xs[0]; var py = ys[0]
                val f0 = ((bottomY - py) / plotH).coerceIn(0f, 1f)
                fv[0] = px; fv[1] = py; fc[0] = ((fillTopAlpha * f0).toInt() shl 24) or rgb
                fv[2] = px; fv[3] = bottomY; fc[1] = rgb
                var v = 4; var c = 2; var l = 0
                for (i in 1 until BUFFER_SIZE) {
                    val x0 = xs[i - 1]; val y0 = ys[i - 1]; val dx = xs[i] - x0; val dy = ys[i] - y0
                    for (s in 1..SUBDIVISIONS) {
                        val cx = x0 + dx * BEZIER_TX[s]; val cy = y0 + dy * BEZIER_TY[s]
                        lp[l++] = px; lp[l++] = py; lp[l++] = cx; lp[l++] = cy
                        val f = ((bottomY - cy) / plotH).coerceIn(0f, 1f)
                        fv[v++] = cx; fv[v++] = cy; fc[c++] = ((fillTopAlpha * f).toInt() shl 24) or rgb
                        fv[v++] = cx; fv[v++] = bottomY; fc[c++] = rgb
                        px = cx; py = cy
                    }
                }
            } else {
                val lp = linePath!!.apply { reset(); moveTo(xs[0], ys[0]) }
                val fp = fillPath!!.apply { reset(); moveTo(xs[0], bottomY); lineTo(xs[0], ys[0]) }
                for (i in 1 until BUFFER_SIZE) {
                    val midX = (xs[i - 1] + xs[i]) * 0.5f
                    lp.cubicTo(midX, ys[i - 1], midX, ys[i], xs[i], ys[i])
                    fp.cubicTo(midX, ys[i - 1], midX, ys[i], xs[i], ys[i])
                }
                fp.lineTo(xs[BUFFER_SIZE - 1], bottomY); fp.close()
            }
        }

        fun draw(canvas: Canvas) {
            if (useGpuPrimitives) {
                canvas.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, CURVE_POINTS * 4, fillVerts!!, 0, null, 0, fillColors!!, 0, null, 0, 0, vertexFillPaint)
                canvas.drawLines(linePts!!, 0, LINE_FLOAT_COUNT, strokePaint)
            } else {
                canvas.drawPath(fillPath!!, fillPaint!!); canvas.drawPath(linePath!!, strokePaint)
            }
        }
    }

    companion object {
        private const val CAPACITY = 40; private const val BUFFER_SIZE = CAPACITY + 1
        private const val SUBDIVISIONS = 6; private const val CURVE_POINTS = CAPACITY * SUBDIVISIONS + 1
        private const val LINE_FLOAT_COUNT = (CURVE_POINTS - 1) * 4; private const val POLL_INTERVAL_MS = 1000L; private const val MIN_SCALE = 1024f
        // Exact cubic Bezier weights for control points (x0,y0), (midX,y0), (midX,y1), (x1,y1).
        private val BEZIER_TX = FloatArray(SUBDIVISIONS + 1) { s -> val t = s.toFloat() / SUBDIVISIONS; t * (1.5f - 1.5f * t + t * t) }
        private val BEZIER_TY = FloatArray(SUBDIVISIONS + 1) { s -> val t = s.toFloat() / SUBDIVISIONS; t * t * (3f - 2f * t) }
    }
}
