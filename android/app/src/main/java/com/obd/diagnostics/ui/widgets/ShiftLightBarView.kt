package com.obd.diagnostics.ui.widgets

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class ShiftLightBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var currentRpm: Float = 0f
    private var shiftRpm: Float = 4500f
    private val ledCount = 12
    private val rect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val offColor = Color.parseColor("#1B212A")
    private val greenColor = Color.parseColor("#22C55E")
    private val amberColor = Color.parseColor("#F59E0B")
    private val redColor = Color.parseColor("#EF4444")

    fun setRpm(rpm: Float, shiftTarget: Float) {
        currentRpm = rpm.coerceAtLeast(0f)
        shiftRpm = shiftTarget.coerceAtLeast(2000f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val gap = (w * 0.015f).coerceAtLeast(4f)
        val segW = (w - gap * (ledCount - 1)) / ledCount
        val radius = h * 0.35f

        val startRpm = shiftRpm * 0.30f
        val litFrac = ((currentRpm - startRpm) / (shiftRpm - startRpm)).coerceIn(0f, 1f)
        val litCount = if (currentRpm < 500f) 0 else (litFrac * ledCount).toInt().coerceIn(0, ledCount)

        for (i in 0 until ledCount) {
            val left = i * (segW + gap)
            rect.set(left, 0f, left + segW, h)
            paint.color = if (i < litCount) {
                when {
                    i >= 9 -> redColor
                    i >= 5 -> amberColor
                    else -> greenColor
                }
            } else {
                offColor
            }
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
    }
}
