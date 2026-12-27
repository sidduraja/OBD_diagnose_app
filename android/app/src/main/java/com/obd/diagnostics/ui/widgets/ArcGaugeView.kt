package com.obd.diagnostics.ui.widgets

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class ArcGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var label: String = "GAUGE"
    private var unit: String = ""
    private var badge: String = ""
    private var minValue: Float = 0f
    private var maxValue: Float = 100f
    private var displayValue: Float = 0f
    private var peakValue: Float = 0f
    private var showPeak: Boolean = true
    private var formatPattern: String = "%.0f"
    private var accentColor: Int = Color.parseColor("#38BDF8")
    private var warnColor: Int = Color.parseColor("#F59E0B")
    private var critColor: Int = Color.parseColor("#EF4444")
    private var lowColor: Int = Color.parseColor("#38BDF8")
    private var warnFraction: Float = 0.65f
    private var critFraction: Float = 0.85f
    private var invertAlert: Boolean = false
    private var dynamicColorOverride: Int? = null

    private var valueAnimator: ValueAnimator? = null
    private val arcBounds = RectF()
    private val startAngle = 135f
    private val sweepAngle = 270f
    private val tickCount = 24

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#1E2530")
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = accentColor
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#334155")
    }
    private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#F8FAFC")
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#F8FAFC")
    }
    private val hubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#12161C")
    }
    private val hubStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#334155")
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F3F4F6")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9CA3AF")
        textAlign = Paint.Align.CENTER
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9CA3AF")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    fun configure(
        label: String,
        unit: String,
        minVal: Float,
        maxVal: Float,
        format: String = "%.0f",
        normalColor: Int = Color.parseColor("#22C55E"),
        warnColor: Int = Color.parseColor("#F59E0B"),
        critColor: Int = Color.parseColor("#EF4444"),
        warnAt: Float = 0.65f,
        critAt: Float = 0.85f,
        showPeak: Boolean = true,
        badge: String = "",
        invertAlert: Boolean = false,
        lowColor: Int = Color.parseColor("#38BDF8")
    ) {
        this.label = label
        this.unit = unit
        this.minValue = minVal
        this.maxValue = maxVal.coerceAtLeast(minVal + 0.01f)
        this.formatPattern = format
        this.accentColor = normalColor
        this.warnColor = warnColor
        this.critColor = critColor
        this.warnFraction = warnAt
        this.critFraction = critAt
        this.showPeak = showPeak
        this.badge = badge
        this.invertAlert = invertAlert
        this.lowColor = lowColor
        invalidate()
    }

    fun setBadge(text: String) {
        if (badge == text) return
        badge = text
        invalidate()
    }

    fun resetPeak() {
        peakValue = minValue
        invalidate()
    }

    fun setValue(target: Float, animate: Boolean = true, colorOverride: Int? = null) {
        val clamped = target.coerceIn(minValue, maxValue)
        dynamicColorOverride = colorOverride
        if (clamped > peakValue) {
            peakValue = clamped
        }
        if (!animate || kotlin.math.abs(clamped - displayValue) < (maxValue - minValue) * 0.002f) {
            valueAnimator?.cancel()
            displayValue = clamped
            invalidate()
            return
        }
        valueAnimator?.cancel()
        valueAnimator = ValueAnimator.ofFloat(displayValue, clamped).apply {
            duration = 190L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                displayValue = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        valueAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun resolveActiveColor(frac: Float): Int {
        dynamicColorOverride?.let { return it }
        return if (invertAlert) {
            when {
                frac <= 0.30f -> critColor
                frac <= 0.48f || frac >= 0.88f -> warnColor
                else -> accentColor
            }
        } else {
            when {
                frac >= critFraction -> critColor
                frac >= warnFraction -> warnColor
                frac < 0.04f && lowColor != accentColor -> lowColor
                else -> accentColor
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val size = min(w, h)
        if (size <= 0f) return

        val cx = w / 2f
        val cy = h / 2f + size * 0.03f
        val stroke = (size * 0.078f).coerceAtLeast(6f)
        val radius = size * 0.42f

        arcBounds.set(cx - radius, cy - radius, cx + radius, cy + radius)
        trackPaint.strokeWidth = stroke
        progressPaint.strokeWidth = stroke

        val frac = ((displayValue - minValue) / (maxValue - minValue)).coerceIn(0f, 1f)
        val activeColor = resolveActiveColor(frac)
        progressPaint.color = activeColor

        canvas.drawArc(arcBounds, startAngle, sweepAngle, false, trackPaint)

        val tickOuter = radius - stroke * 0.72f
        val tickInnerMajor = tickOuter - size * 0.055f
        val tickInnerMinor = tickOuter - size * 0.030f
        tickPaint.strokeWidth = (size * 0.012f).coerceAtLeast(1.5f)
        for (i in 0..tickCount) {
            val t = i.toFloat() / tickCount
            val angleRad = Math.toRadians((startAngle + sweepAngle * t).toDouble())
            val isMajor = i % 6 == 0
            val inner = if (isMajor) tickInnerMajor else tickInnerMinor
            tickPaint.color = when {
                !invertAlert && t >= critFraction -> critColor
                !invertAlert && t >= warnFraction -> warnColor
                t <= frac -> activeColor
                else -> Color.parseColor("#334155")
            }
            val x1 = cx + (tickOuter * cos(angleRad)).toFloat()
            val y1 = cy + (tickOuter * sin(angleRad)).toFloat()
            val x2 = cx + (inner * cos(angleRad)).toFloat()
            val y2 = cy + (inner * sin(angleRad)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, tickPaint)
        }

        val activeSweep = sweepAngle * frac
        if (activeSweep > 0.5f) {
            canvas.drawArc(arcBounds, startAngle, activeSweep, false, progressPaint)
        }

        if (showPeak && peakValue > minValue + (maxValue - minValue) * 0.02f) {
            val pFrac = ((peakValue - minValue) / (maxValue - minValue)).coerceIn(0f, 1f)
            val pRad = Math.toRadians((startAngle + sweepAngle * pFrac).toDouble())
            peakPaint.strokeWidth = (size * 0.020f).coerceAtLeast(2.5f)
            val px1 = cx + ((radius - stroke * 0.45f) * cos(pRad)).toFloat()
            val py1 = cy + ((radius - stroke * 0.45f) * sin(pRad)).toFloat()
            val px2 = cx + ((radius + stroke * 0.45f) * cos(pRad)).toFloat()
            val py2 = cy + ((radius + stroke * 0.45f) * sin(pRad)).toFloat()
            canvas.drawLine(px1, py1, px2, py2, peakPaint)
        }

        val needleRad = Math.toRadians((startAngle + activeSweep).toDouble())
        val nStart = radius * 0.44f
        val nEnd = radius - stroke * 0.35f
        needlePaint.strokeWidth = (size * 0.022f).coerceAtLeast(2.5f)
        needlePaint.color = activeColor
        canvas.drawLine(
            cx + (nStart * cos(needleRad)).toFloat(),
            cy + (nStart * sin(needleRad)).toFloat(),
            cx + (nEnd * cos(needleRad)).toFloat(),
            cy + (nEnd * sin(needleRad)).toFloat(),
            needlePaint
        )

        val hubRadius = size * 0.032f
        hubStrokePaint.strokeWidth = (size * 0.01f).coerceAtLeast(1.2f)
        canvas.drawCircle(cx, cy + size * 0.01f, hubRadius, hubPaint)
        canvas.drawCircle(cx, cy + size * 0.01f, hubRadius, hubStrokePaint)

        valuePaint.textSize = size * 0.21f
        valuePaint.color = activeColor
        val valText = formatPattern.format(displayValue)
        canvas.drawText(valText, cx, cy + size * 0.08f, valuePaint)

        unitPaint.textSize = size * 0.085f
        canvas.drawText(unit, cx, cy + size * 0.19f, unitPaint)

        labelPaint.textSize = size * 0.082f
        canvas.drawText(label, cx, cy + radius * 0.86f, labelPaint)

        if (badge.isNotEmpty()) {
            badgePaint.textSize = size * 0.07f
            badgePaint.color = Color.parseColor("#38BDF8")
            canvas.drawText(badge, cx, cy - radius * 0.34f, badgePaint)
        }
    }
}
