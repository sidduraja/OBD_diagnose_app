package com.obd.diagnostics.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ProgressBar

object AnimExt {
    private val decel = DecelerateInterpolator()

    fun attachPressScale(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(75L).setInterpolator(decel).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120L).setInterpolator(decel).start()
                }
            }
            false
        }
    }

    fun startPulse(view: View): ObjectAnimator {
        return ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0.35f).apply {
            duration = 950L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    fun stopPulse(view: View, animator: ObjectAnimator?) {
        animator?.cancel()
        view.alpha = 1f
    }

    fun animateProgress(bar: ProgressBar, target: Int) {
        val clamped = target.coerceIn(0, bar.max)
        if (bar.progress == clamped) return
        val old = bar.tag as? ObjectAnimator
        old?.cancel()
        val anim = ObjectAnimator.ofInt(bar, "progress", bar.progress, clamped).apply {
            duration = 170L
            interpolator = decel
            start()
        }
        bar.tag = anim
    }

    fun lerpColor(from: Int, to: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t).toInt()
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * t).toInt()
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * t).toInt()
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t).toInt()
        return Color.argb(a, r, g, b)
    }
}
