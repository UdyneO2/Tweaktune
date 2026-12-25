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
 * Speedometer mini berbasis Canvas: track arc 240°, progress arc, jarum, angka, dan label.
 * Progress dianimasikan halus saat nilai berubah.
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
        typeface = Typeface.DEFAULT_BOLD
        color = context.getColor(R.color.t_on_surface)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = context.getColor(R.color.t_on_variant)
    }
    private val oval = RectF()

    private val startAngle = 150f
    private val sweepAngle = 240f

    /** Set nilai 0..1. Bila animate=true, jarum dan arc bergerak halus ke nilai baru. */
    fun setProgress(p: Float, animate: Boolean) {
        val target = p.coerceIn(0f, 1f)
        animator?.cancel()
        if (!animate) {
            animProgress = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(animProgress, target).apply {
            duration = 750
            interpolator = DecelerateInterpolator()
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
        val sw = size * 0.085f
        val r = size / 2f - sw - size * 0.04f
        oval.set(cx - r, cy - r, cx + r, cy + r)

        trackPaint.strokeWidth = sw
        canvas.drawArc(oval, startAngle, sweepAngle, false, trackPaint)

        arcPaint.strokeWidth = sw
        arcPaint.color = accent
        if (animProgress > 0.001f) {
            canvas.drawArc(oval, startAngle, sweepAngle * animProgress, false, arcPaint)
        }

        // Jarum penunjuk
        val angle = Math.toRadians((startAngle + sweepAngle * animProgress).toDouble())
        val inner = r * 0.20f
        val outer = r - sw * 0.55f
        val nx = cx + outer * cos(angle).toFloat()
        val ny = cy + outer * sin(angle).toFloat()
        val ix = cx + inner * cos(angle + Math.PI).toFloat()
        val iy = cy + inner * sin(angle + Math.PI).toFloat()
        needlePaint.strokeWidth = sw * 0.42f
        canvas.drawLine(ix, iy, nx, ny, needlePaint)

        hubPaint.color = accent
        canvas.drawCircle(cx, cy, sw * 0.55f, hubPaint)
        hubPaint.color = context.getColor(R.color.t_on_surface)
        canvas.drawCircle(cx, cy, sw * 0.22f, hubPaint)

        // Angka skor di tengah bawah, label kecil di bawahnya
        valuePaint.textSize = size * 0.21f
        canvas.drawText(valueText, cx, cy + size * 0.30f, valuePaint)
        labelPaint.textSize = size * 0.11f
        canvas.drawText(label, cx, cy + size * 0.43f, labelPaint)
    }
}
