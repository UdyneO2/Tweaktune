package com.tweak.tuner

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Speedometer mini v3.0 (Obsidian Slate & Precision Teal):
 * track arc 240°, tick marks presisi, progress arc membulat, jarum ramping, dan angka tabular.
 */
class GaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var label: String = ""
        set(v) { field = v; invalidate() }

    var valueText: String = "–"
        set(v) { field = v; invalidate() }

    var accent: Int = context.getColor(R.color.t_primary)

    private var animProgress = 0f
    private var animator: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = context.getColor(R.color.t_container)
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = context.getColor(R.color.t_outline)
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = context.getColor(R.color.t_on_surface)
    }
    private val hubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        fontFeatureSettings = "tnum"
        color = context.getColor(R.color.t_on_surface)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.08f
        color = context.getColor(R.color.t_on_variant)
    }
    private val oval = RectF()

    private val startAngle = 150f
    private val sweepAngle = 240f

    fun setProgress(p: Float, animate: Boolean) {
        val target = p.coerceIn(0f, 1f)
        animator?.cancel()
        if (!animate) {
            animProgress = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(animProgress, target).apply {
            duration = 680
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                animProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val size = min(w, h)
        val sw = size * 0.082f
        val r = size / 2f - sw - size * 0.05f
        oval.set(cx - r, cy - r, cx + r, cy + r)

        // Track arc
        trackPaint.strokeWidth = sw
        canvas.drawArc(oval, startAngle, sweepAngle, false, trackPaint)

        // Subtle inner precision ticks (12 steps)
        val tickOuter = r - sw * 0.85f
        val tickInner = tickOuter - size * 0.035f
        tickPaint.strokeWidth = size * 0.016f
        for (i in 0..12) {
            val a = Math.toRadians((startAngle + sweepAngle * (i / 12f)).toDouble())
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            canvas.drawLine(cx + tickInner * ca, cy + tickInner * sa, cx + tickOuter * ca, cy + tickOuter * sa, tickPaint)
        }

        // Progress arc
        arcPaint.strokeWidth = sw
        arcPaint.color = accent
        if (animProgress > 0.001f) {
            canvas.drawArc(oval, startAngle, sweepAngle * animProgress, false, arcPaint)
        }

        // Needle
        val angle = Math.toRadians((startAngle + sweepAngle * animProgress).toDouble())
        val inner = r * 0.18f
        val outer = r - sw * 0.6f
        val nx = cx + outer * cos(angle).toFloat()
        val ny = cy + outer * sin(angle).toFloat()
        val ix = cx + inner * cos(angle + Math.PI).toFloat()
        val iy = cy + inner * sin(angle + Math.PI).toFloat()
        needlePaint.strokeWidth = sw * 0.36f
        canvas.drawLine(ix, iy, nx, ny, needlePaint)

        // Center hub
        hubPaint.color = accent
        canvas.drawCircle(cx, cy, sw * 0.56f, hubPaint)
        hubPaint.color = context.getColor(R.color.t_card)
        canvas.drawCircle(cx, cy, sw * 0.24f, hubPaint)

        // Numeric value & uppercase label
        valuePaint.textSize = size * 0.21f
        canvas.drawText(valueText, cx, cy + size * 0.30f, valuePaint)
        labelPaint.textSize = size * 0.105f
        canvas.drawText(label.uppercase(), cx, cy + size * 0.44f, labelPaint)
    }
}
