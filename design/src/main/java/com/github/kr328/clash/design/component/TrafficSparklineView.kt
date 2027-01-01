package com.github.kr328.clash.design.component

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import com.github.kr328.clash.design.util.formatByteSpeed
import com.github.kr328.clash.design.util.resolveThemedColor
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Continuous 120Hz scrolling dual-series live traffic sparkline (zero allocations in [onDraw]).
 *
 * On Android 9+ (API 28+, Skia HWUI), renders the smooth cubic Bezier curve and vertical gradient
 * fill using pre-allocated GPU vertex strips (`drawVertices`) and line segments (`drawLines`)
 * instead of mutating `Path` objects every 500ms. This avoids Skia's software path-mask texture
 * cache growing by tens of megabytes during live monitoring while keeping identical visuals.
 * On Android 5.0–8.1 (API 21–27), falls back to the classic `Path` + `LinearGradient` pipeline
 * for full compatibility with legacy HWUI.
 */
class TrafficSparklineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val useGpuPrimitives = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    private val density = context.resources.displayMetrics.density
    private val scaleTextSizePx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        9.5f,
        context.resources.displayMetrics,
    )
    private val colorSurface = context.resolveThemedColor(com.google.android.material.R.attr.colorSurface)
    private val colorOnSurface = context.resolveThemedColor(com.google.android.material.R.attr.colorOnSurface)
    private val isDarkSurface = ColorUtils.calculateLuminance(colorSurface) < 0.5

    // Cohesive CMFA Sapphire-Blue (download) & Indigo-Violet (upload) palette.
    val downloadColor: Int = if (isDarkSurface) 0xFF60A5FA.toInt() else 0xFF2563EB.toInt()
    val uploadColor: Int = if (isDarkSurface) 0xFFA78BFA.toInt() else 0xFF6366F1.toInt()

    private val downFillTopAlpha: Int = if (isDarkSurface) 78 else 62
    private val upFillTopAlpha: Int = if (isDarkSurface) 54 else 42
    private val downFillRgb: Int = downloadColor and 0x00FFFFFF
    private val upFillRgb: Int = uploadColor and 0x00FFFFFF

    private val downSamples = FloatArray(BUFFER_SIZE)
    private val upSamples = FloatArray(BUFFER_SIZE)
    private var head: Int = 0

    private val xs = FloatArray(BUFFER_SIZE)
    private val downYs = FloatArray(BUFFER_SIZE)
    private val upYs = FloatArray(BUFFER_SIZE)

    // Pre-allocated static dashed mid-guide segments (avoids DashPathEffect mask texture on all APIs).
    private var midGridLines = FloatArray(0)
    private var midGridLineCount: Int = 0

    // API 28+ zero-texture GPU primitive buffers (allocated only on API 28+).
    private val downFillVerts: FloatArray? = if (useGpuPrimitives) FloatArray(CURVE_POINTS * 4) else null
    private val downFillColors: IntArray? = if (useGpuPrimitives) IntArray(CURVE_POINTS * 2) else null
    private val upFillVerts: FloatArray? = if (useGpuPrimitives) FloatArray(CURVE_POINTS * 4) else null
    private val upFillColors: IntArray? = if (useGpuPrimitives) IntArray(CURVE_POINTS * 2) else null
    private val downLinePts: FloatArray? = if (useGpuPrimitives) FloatArray((CURVE_POINTS - 1) * 4) else null
    private val upLinePts: FloatArray? = if (useGpuPrimitives) FloatArray((CURVE_POINTS - 1) * 4) else null

    // Legacy API 21-27 Path fallback (allocated only on API < 28).
    private val downLinePath: Path? = if (useGpuPrimitives) null else Path()
    private val downFillPath: Path? = if (useGpuPrimitives) null else Path()
    private val upLinePath: Path? = if (useGpuPrimitives) null else Path()
    private val upFillPath: Path? = if (useGpuPrimitives) null else Path()

    private val dashedGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (density * 0.75f).coerceAtLeast(1f)
        color = ColorUtils.setAlphaComponent(colorOnSurface, if (isDarkSurface) 34 else 24)
    }

    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (density * 0.85f).coerceAtLeast(1f)
        strokeCap = Paint.Cap.ROUND
        color = ColorUtils.setAlphaComponent(colorOnSurface, if (isDarkSurface) 42 else 30)
    }

    private val scaleLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = scaleTextSizePx
        textAlign = Paint.Align.RIGHT
        color = ColorUtils.setAlphaComponent(colorOnSurface, if (isDarkSurface) 132 else 118)
    }

    private val downStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 2.0f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = downloadColor
    }

    private val upStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1.5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = uploadColor
    }

    private val vertexFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val downFillPaint: Paint? = if (useGpuPrimitives) null else Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val upFillPaint: Paint? = if (useGpuPrimitives) null else Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val labelYOffset = scaleTextSizePx.coerceAtLeast(density * 10f)
    private val padTop = labelYOffset + density * 4f
    private val padBottom = density * 3f
    private val padEnd = density * 2f
    private val strokeClipPad = density * 2.5f

    private var fromScale = MIN_SCALE
    private var toScale = MIN_SCALE
    private var displayScale = MIN_SCALE
    private var scrollFraction = 1f
    private var paused: Boolean = false
    private var allZero: Boolean = true
    private var drawnFlatZero: Boolean = false
    private var pathsDirty: Boolean = true
    private var builtPathScale: Float = MIN_SCALE
    private var cachedLeftX: Float = 0f
    private var cachedRightX: Float = 0f
    private var cachedTopY: Float = 0f
    private var cachedBottomY: Float = 0f
    private var cachedPlotH: Float = 1f
    private var cachedStepX: Float = 0f
    private var cachedPeakBytes: Long = MIN_SCALE.toLong()
    private var cachedPeakLabel: String = formatByteSpeed(MIN_SCALE.toLong())

    private val scrollAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = POLL_INTERVAL_MS
        interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            val t = anim.animatedValue as Float
            scrollFraction = t
            val inv = 1f - t
            val scaleEase = 1f - inv * inv * inv
            displayScale = fromScale + (toScale - fromScale) * scaleEase
            invalidate()
        }
    }

    fun push(downSpeed: Long, upSpeed: Long) {
        val d = downSpeed.coerceAtLeast(0L).toFloat()
        val u = upSpeed.coerceAtLeast(0L).toFloat()

        // Overwrite the oldest off-screen slot and advance head so previous point [1..40]
        // becomes [0..39] at the exact same pixel positions when scrollFraction resets to 0f.
        downSamples[head] = d
        upSamples[head] = u
        head = (head + 1) % BUFFER_SIZE

        var rawMax = 0f
        for (i in 0 until BUFFER_SIZE) {
            val m = max(downSamples[i], upSamples[i])
            if (m > rawMax) rawMax = m
        }

        val isAllZero = rawMax == 0f
        allZero = isAllZero

        if (isAllZero && displayScale <= MIN_SCALE * 1.001f) {
            scrollAnimator.cancel()
            scrollFraction = 1f
            fromScale = MIN_SCALE
            toScale = MIN_SCALE
            displayScale = MIN_SCALE
            val minBytes = MIN_SCALE.toLong()
            if (cachedPeakBytes != minBytes) {
                cachedPeakBytes = minBytes
                cachedPeakLabel = formatByteSpeed(minBytes)
                drawnFlatZero = false
            }
            if (!drawnFlatZero) {
                invalidate()
            }
            return
        }

        drawnFlatZero = false
        pathsDirty = true

        val targetScale = max(rawMax * 1.15f, MIN_SCALE)
        fromScale = displayScale
        toScale = if (targetScale >= displayScale) {
            targetScale
        } else {
            val decayed = max(displayScale * 0.78f + targetScale * 0.22f, MIN_SCALE)
            if ((decayed - targetScale) <= targetScale * 0.03f) targetScale else decayed
        }

        val peakBytes = toScale.roundToLong().coerceAtLeast(MIN_SCALE.toLong())
        if (peakBytes != cachedPeakBytes) {
            cachedPeakBytes = peakBytes
            cachedPeakLabel = formatByteSpeed(peakBytes)
        }

        scrollAnimator.cancel()
        if (!paused && isAttachedToWindow && visibility == VISIBLE && windowVisibility == VISIBLE) {
            scrollFraction = 0f
            scrollAnimator.start()
        } else {
            scrollFraction = 1f
            displayScale = toScale
            invalidate()
        }
    }

    fun reset() {
        scrollAnimator.cancel()
        head = 0
        fromScale = MIN_SCALE
        toScale = MIN_SCALE
        displayScale = MIN_SCALE
        scrollFraction = 1f
        allZero = true
        drawnFlatZero = false
        pathsDirty = true
        builtPathScale = MIN_SCALE
        cachedPeakBytes = MIN_SCALE.toLong()
        cachedPeakLabel = formatByteSpeed(MIN_SCALE.toLong())
        downSamples.fill(0f)
        upSamples.fill(0f)
        invalidate()
    }

    fun setPaused(paused: Boolean) {
        if (this.paused == paused) return
        this.paused = paused
        if (paused) {
            scrollAnimator.cancel()
        }
        val targetAlpha = if (paused) 0.42f else 1.0f
        animate().cancel()
        if (isAttachedToWindow) {
            animate().alpha(targetAlpha).setDuration(180L).start()
        } else {
            alpha = targetAlpha
        }
    }

    fun cancelAnimations() {
        scrollAnimator.cancel()
        animate().cancel()
        alpha = if (paused) 0.42f else 1.0f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        drawnFlatZero = false
        pathsDirty = true
        if (w <= 0 || h <= 0) return

        val leftX = paddingStart.toFloat()
        val rightX = (w - paddingEnd - padEnd).coerceAtLeast(leftX + 1f)
        val topY = padTop
        val bottomY = (h - padBottom).coerceAtLeast(topY + 1f)
        val midY = topY + (bottomY - topY) * 0.5f

        cachedLeftX = leftX
        cachedRightX = rightX
        cachedTopY = topY
        cachedBottomY = bottomY
        cachedPlotH = (bottomY - topY).coerceAtLeast(1f)
        cachedStepX = (rightX - leftX) / (CAPACITY - 1).toFloat()

        // Precompute static un-shifted X slots spanning [leftX .. rightX + stepX] once per size change.
        for (i in 0 until BUFFER_SIZE) {
            xs[i] = leftX + i * cachedStepX
        }

        // Precompute dashed mid-guide segments as plain line pairs (zero PathEffect mask textures).
        val dashLen = (density * 3f).coerceAtLeast(2f)
        val period = dashLen * 2f
        val maxDashes = (((rightX - leftX) / period).toInt() + 2).coerceAtLeast(1)
        if (midGridLines.size < maxDashes * 4) {
            midGridLines = FloatArray(maxDashes * 4)
        }
        var outIdx = 0
        var x = leftX
        while (x < rightX && outIdx + 3 < midGridLines.size) {
            val endX = (x + dashLen).coerceAtMost(rightX)
            midGridLines[outIdx++] = x
            midGridLines[outIdx++] = midY
            midGridLines[outIdx++] = endX
            midGridLines[outIdx++] = midY
            x += period
        }
        midGridLineCount = outIdx

        if (!useGpuPrimitives) {
            downFillPaint?.shader = LinearGradient(
                0f,
                topY,
                0f,
                bottomY,
                ColorUtils.setAlphaComponent(downloadColor, downFillTopAlpha),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )

            upFillPaint?.shader = LinearGradient(
                0f,
                topY,
                0f,
                bottomY,
                ColorUtils.setAlphaComponent(uploadColor, upFillTopAlpha),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
    }

    override fun onDetachedFromWindow() {
        cancelAnimations()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (width <= 0 || height <= 0 || cachedStepX <= 0f) return

        val leftX = cachedLeftX
        val rightX = cachedRightX
        val topY = cachedTopY
        val bottomY = cachedBottomY

        // Delicate dashed mid-guide, crisp baseline, and cached peak scale label outside clip.
        if (midGridLineCount >= 4) {
            canvas.drawLines(midGridLines, 0, midGridLineCount, dashedGridPaint)
        }
        canvas.drawLine(leftX, bottomY, rightX, bottomY, baselinePaint)
        canvas.drawText(cachedPeakLabel, rightX, labelYOffset, scaleLabelPaint)

        if (allZero) {
            canvas.drawLine(leftX, bottomY, rightX, bottomY, downStrokePaint)
            drawnFlatZero = displayScale <= MIN_SCALE * 1.001f && cachedPeakBytes == MIN_SCALE.toLong()
            return
        }
        drawnFlatZero = false

        val scale = displayScale.coerceAtLeast(MIN_SCALE)
        val scaleRatio = builtPathScale / scale
        if (pathsDirty || scaleRatio < 0.85f || scaleRatio > 1.18f) {
            val buildScale = if (pathsDirty) {
                val maxEndpoint = max(fromScale, toScale).coerceAtLeast(MIN_SCALE)
                val targetEnd = toScale.coerceAtLeast(MIN_SCALE)
                if (maxEndpoint / scale in 0.85f..1.18f && maxEndpoint / targetEnd in 0.85f..1.18f) {
                    maxEndpoint
                } else {
                    scale
                }
            } else {
                scale
            }
            rebuildGeometry(buildScale, bottomY, cachedPlotH)
        }

        val sy = builtPathScale / scale
        val saveCount = canvas.save()
        canvas.clipRect(leftX, topY - strokeClipPad, rightX, bottomY + strokeClipPad)
        canvas.translate(-scrollFraction * cachedStepX, 0f)
        if (sy != 1f) {
            canvas.scale(1f, sy, 0f, bottomY)
        }

        if (useGpuPrimitives) {
            // Pure GPU triangle-strip gradient fills + AA line strokes (zero Skia path-mask textures).
            canvas.drawVertices(
                Canvas.VertexMode.TRIANGLE_STRIP,
                CURVE_POINTS * 4,
                upFillVerts!!,
                0,
                null,
                0,
                upFillColors!!,
                0,
                null,
                0,
                0,
                vertexFillPaint,
            )
            canvas.drawLines(upLinePts!!, 0, LINE_FLOAT_COUNT, upStrokePaint)

            canvas.drawVertices(
                Canvas.VertexMode.TRIANGLE_STRIP,
                CURVE_POINTS * 4,
                downFillVerts!!,
                0,
                null,
                0,
                downFillColors!!,
                0,
                null,
                0,
                0,
                vertexFillPaint,
            )
            canvas.drawLines(downLinePts!!, 0, LINE_FLOAT_COUNT, downStrokePaint)
        } else {
            canvas.drawPath(upFillPath!!, upFillPaint!!)
            canvas.drawPath(upLinePath!!, upStrokePaint)
            canvas.drawPath(downFillPath!!, downFillPaint!!)
            canvas.drawPath(downLinePath!!, downStrokePaint)
        }

        canvas.restoreToCount(saveCount)
    }

    private fun rebuildGeometry(scale: Float, bottomY: Float, plotH: Float) {
        builtPathScale = scale
        pathsDirty = false

        for (i in 0 until BUFFER_SIZE) {
            val idx = sampleIndex(i)
            downYs[i] = bottomY - (downSamples[idx] / scale).coerceIn(0f, 1f) * plotH
            upYs[i] = bottomY - (upSamples[idx] / scale).coerceIn(0f, 1f) * plotH
        }

        if (useGpuPrimitives) {
            buildSmoothPrimitives(
                ys = upYs,
                bottomY = bottomY,
                plotH = plotH,
                topAlpha = upFillTopAlpha,
                rgb = upFillRgb,
                fillVerts = upFillVerts!!,
                fillColors = upFillColors!!,
                linePts = upLinePts!!,
            )
            buildSmoothPrimitives(
                ys = downYs,
                bottomY = bottomY,
                plotH = plotH,
                topAlpha = downFillTopAlpha,
                rgb = downFillRgb,
                fillVerts = downFillVerts!!,
                fillColors = downFillColors!!,
                linePts = downLinePts!!,
            )
        } else {
            buildLegacyPaths(upLinePath!!, upFillPath!!, upYs, bottomY)
            buildLegacyPaths(downLinePath!!, downFillPath!!, downYs, bottomY)
        }
    }

    private fun buildSmoothPrimitives(
        ys: FloatArray,
        bottomY: Float,
        plotH: Float,
        topAlpha: Int,
        rgb: Int,
        fillVerts: FloatArray,
        fillColors: IntArray,
        linePts: FloatArray,
    ) {
        var vIdx = 0
        var cIdx = 0
        var lIdx = 0

        var prevCurveX = xs[0]
        var prevCurveY = ys[0]

        val startFrac = ((bottomY - prevCurveY) / plotH).coerceIn(0f, 1f)
        fillVerts[vIdx++] = prevCurveX
        fillVerts[vIdx++] = prevCurveY
        fillColors[cIdx++] = ((topAlpha * startFrac).toInt() shl 24) or rgb
        fillVerts[vIdx++] = prevCurveX
        fillVerts[vIdx++] = bottomY
        fillColors[cIdx++] = rgb // alpha 0 with matching RGB avoids darkening along gradient fade

        for (i in 1 until BUFFER_SIZE) {
            val x0 = xs[i - 1]
            val y0 = ys[i - 1]
            val dx = xs[i] - x0
            val dy = ys[i] - y0

            for (s in 1..SUBDIVISIONS) {
                val cx = x0 + dx * BEZIER_TX[s]
                val cy = y0 + dy * BEZIER_TY[s]

                linePts[lIdx++] = prevCurveX
                linePts[lIdx++] = prevCurveY
                linePts[lIdx++] = cx
                linePts[lIdx++] = cy

                val frac = ((bottomY - cy) / plotH).coerceIn(0f, 1f)
                fillVerts[vIdx++] = cx
                fillVerts[vIdx++] = cy
                fillColors[cIdx++] = ((topAlpha * frac).toInt() shl 24) or rgb
                fillVerts[vIdx++] = cx
                fillVerts[vIdx++] = bottomY
                fillColors[cIdx++] = rgb

                prevCurveX = cx
                prevCurveY = cy
            }
        }
    }

    private fun buildLegacyPaths(
        linePath: Path,
        fillPath: Path,
        ys: FloatArray,
        bottomY: Float,
    ) {
        linePath.reset()
        fillPath.reset()

        val startX = xs[0]
        val startY = ys[0]
        linePath.moveTo(startX, startY)
        fillPath.moveTo(startX, bottomY)
        fillPath.lineTo(startX, startY)

        for (i in 1 until BUFFER_SIZE) {
            val prevX = xs[i - 1]
            val prevY = ys[i - 1]
            val currX = xs[i]
            val currY = ys[i]
            val midX = (prevX + currX) * 0.5f

            linePath.cubicTo(midX, prevY, midX, currY, currX, currY)
            fillPath.cubicTo(midX, prevY, midX, currY, currX, currY)
        }

        fillPath.lineTo(xs[BUFFER_SIZE - 1], bottomY)
        fillPath.close()
    }

    private fun sampleIndex(offset: Int): Int {
        return (head + offset) % BUFFER_SIZE
    }

    companion object {
        private const val CAPACITY = 40
        private const val BUFFER_SIZE = CAPACITY + 1
        private const val SUBDIVISIONS = 6
        private const val CURVE_POINTS = CAPACITY * SUBDIVISIONS + 1
        private const val LINE_FLOAT_COUNT = (CURVE_POINTS - 1) * 4
        private const val POLL_INTERVAL_MS = 500L
        private const val MIN_SCALE = 1024f

        // Exact cubic Bezier weights for control points (x0,y0), (midX,y0), (midX,y1), (x1,y1).
        private val BEZIER_TX = FloatArray(SUBDIVISIONS + 1) { s ->
            val t = s.toFloat() / SUBDIVISIONS.toFloat()
            t * (1.5f - 1.5f * t + t * t)
        }
        private val BEZIER_TY = FloatArray(SUBDIVISIONS + 1) { s ->
            val t = s.toFloat() / SUBDIVISIONS.toFloat()
            t * t * (3f - 2f * t)
        }
    }
}
